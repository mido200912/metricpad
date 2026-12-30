package dev.metricpad.app.feature.vault.viewer

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.metricpad.app.R
import dev.metricpad.app.core.media.InMemoryImageDecoder
import dev.metricpad.app.core.storage.VaultItem
import dev.metricpad.app.ui.theme.LocalMetricPadColors
import kotlin.math.abs

/**
 * Full-screen matte black zoomable photo viewer with HorizontalPager swiping across filtered
 * photos. Decrypts subsampled EXIF-oriented bitmaps directly in memory with zero disk cache.
 */
@Composable
fun PhotoViewerScreen(
    photos: List<VaultItem>,
    initialItemId: String,
    imageDecoder: InMemoryImageDecoder,
    onToggleFavorite: (VaultItem) -> Unit,
    onShowInfo: (VaultItem) -> Unit,
    onExport: (VaultItem) -> Unit,
    onRequestDelete: (VaultItem) -> Unit,
    onBack: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    if (photos.isEmpty()) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    val startIndex = remember(initialItemId) {
        photos.indexOfFirst { it.id == initialItemId }.coerceAtLeast(0)
    }
    val pagerState = rememberPagerState(
        initialPage = startIndex.coerceIn(0, (photos.size - 1).coerceAtLeast(0)),
        pageCount = { photos.size }
    )

    var overlayVisible by remember { mutableStateOf(true) }

    // Evict decoded full-resolution viewer bitmaps immediately when leaving photo viewer.
    DisposableEffect(imageDecoder) {
        onDispose { imageDecoder.evictAll() }
    }

    val currentItem = photos.getOrNull(pagerState.currentPage) ?: photos.first()

    // Preload adjacent pages gently for smooth swiping while keeping pager cache tiny.
    LaunchedEffect(pagerState.currentPage, photos) {
        val prev = photos.getOrNull(pagerState.currentPage - 1)
        val next = photos.getOrNull(pagerState.currentPage + 1)
        if (prev != null) imageDecoder.decodePhoto(prev.meta.contentFileUuid)
        if (next != null) imageDecoder.decodePhoto(next.meta.contentFileUuid)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            key = { index -> photos[index].id },
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val photo = photos[page]
            ZoomablePhotoPage(
                item = photo,
                imageDecoder = imageDecoder,
                isCurrentPage = page == pagerState.currentPage,
                onSingleTap = { overlayVisible = !overlayVisible }
            )
        }

        AnimatedVisibility(
            visible = overlayVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .statusBarsPadding()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.setup_back_cd),
                        tint = colors.textPrimary
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = currentItem.meta.originalName,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${pagerState.currentPage + 1} / ${photos.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                }
                IconButton(onClick = { onToggleFavorite(currentItem) }) {
                    Icon(
                        imageVector = if (currentItem.meta.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                        contentDescription = stringResource(R.string.vault_favorite_action),
                        tint = colors.textPrimary
                    )
                }
                IconButton(onClick = { onShowInfo(currentItem) }) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = stringResource(R.string.viewer_info_cd),
                        tint = colors.textPrimary
                    )
                }
                IconButton(onClick = { onExport(currentItem) }) {
                    Icon(
                        imageVector = Icons.Rounded.FileDownload,
                        contentDescription = stringResource(R.string.vault_export_action),
                        tint = colors.textPrimary
                    )
                }
                IconButton(onClick = { onRequestDelete(currentItem) }) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.vault_delete_action),
                        tint = colors.destructive
                    )
                }
            }
        }

        // Subtle navigation bar scrim when overlay is visible
        AnimatedVisibility(
            visible = overlayVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 8.dp)
            )
        }
    }
}

@Composable
private fun ZoomablePhotoPage(
    item: VaultItem,
    imageDecoder: InMemoryImageDecoder,
    isCurrentPage: Boolean,
    onSingleTap: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    var loadFailed by remember(item.id) { mutableStateOf(false) }

    var bitmap by remember(item.meta.contentFileUuid) {
        mutableStateOf(imageDecoder.getCached(item.meta.contentFileUuid))
    }
    LaunchedEffect(item.meta.contentFileUuid) {
        if (bitmap == null) {
            val decoded = imageDecoder.decodePhoto(item.meta.contentFileUuid)
            if (decoded == null) {
                loadFailed = true
            }
            bitmap = decoded
        }
    }

    var scale by remember(item.id) { mutableFloatStateOf(1f) }
    var offset by remember(item.id) { mutableStateOf(Offset.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    // Reset zoom when user swipes away from this page.
    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage && scale != 1f) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    fun clampOffset(candidate: Offset, targetScale: Float): Offset {
        if (targetScale <= 1f || viewportSize == IntSize.Zero) return Offset.Zero
        val maxX = (viewportSize.width * (targetScale - 1f)) / 2f
        val maxY = (viewportSize.height * (targetScale - 1f)) / 2f
        return Offset(
            x = candidate.x.coerceIn(-maxX, maxX),
            y = candidate.y.coerceIn(-maxY, maxY)
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewportSize = it }
            .pointerInput(item.id) {
                detectTapGestures(
                    onTap = { onSingleTap() },
                    onDoubleTap = { tapPos ->
                        if (scale > 1.05f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val targetScale = 2.5f
                            val center = Offset(viewportSize.width / 2f, viewportSize.height / 2f)
                            val focalShift = (center - tapPos) * (targetScale - 1f)
                            scale = targetScale
                            offset = clampOffset(focalShift, targetScale)
                        }
                    }
                )
            }
            .pointerInput(item.id) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var zoomGestureActive = false
                    val touchSlop = viewConfiguration.touchSlop
                    var zoomAccum = 1f
                    var panAccum = Offset.Zero

                    do {
                        val event = awaitPointerEvent()
                        val canceled = event.changes.any { it.isConsumed }
                        if (canceled) break

                        val pointerCount = event.changes.count { it.pressed }
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()

                        if (!zoomGestureActive) {
                            zoomAccum *= zoomChange
                            panAccum += panChange
                            val centroidSize = event.calculateCentroidSize(useCurrent = false)
                            val zoomMotion = abs(1f - zoomAccum) * centroidSize
                            val panMotion = panAccum.getDistance()
                            if (pointerCount > 1 && zoomMotion > touchSlop) {
                                zoomGestureActive = true
                            } else if (scale > 1.01f && panMotion > touchSlop) {
                                zoomGestureActive = true
                            }
                        }

                        // Leave single-finger drags unconsumed at 1x scale so HorizontalPager swipes cleanly.
                        if (zoomGestureActive) {
                            val newScale = (scale * zoomChange).coerceIn(1f, 5f)
                            val newOffset = if (newScale <= 1.01f) {
                                Offset.Zero
                            } else {
                                clampOffset(offset + panChange, newScale)
                            }
                            scale = newScale
                            offset = newOffset
                            event.changes.forEach { change ->
                                if (change.positionChanged()) {
                                    change.consume()
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        when {
            bmp != null && !bmp.isRecycled -> {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = item.meta.originalName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        }
                )
            }
            loadFailed -> {
                Text(
                    text = stringResource(R.string.viewer_load_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary
                )
            }
            else -> {
                CircularProgressIndicator(
                    color = colors.textPrimary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    }
}
