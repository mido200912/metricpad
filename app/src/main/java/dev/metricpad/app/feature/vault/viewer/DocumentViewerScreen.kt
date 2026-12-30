package dev.metricpad.app.feature.vault.viewer

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.metricpad.app.R
import dev.metricpad.app.core.media.PdfTempSession
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultItem
import dev.metricpad.app.core.storage.VaultSessionManager
import dev.metricpad.app.feature.vault.VaultFormatters
import dev.metricpad.app.ui.theme.LocalMetricPadColors

@Composable
fun DocumentViewerScreen(
    item: VaultItem,
    fileStore: VaultFileStore,
    sessionManager: VaultSessionManager,
    onToggleFavorite: () -> Unit,
    onShowInfo: () -> Unit,
    onExport: () -> Unit,
    onRequestDelete: () -> Unit,
    onBack: () -> Unit
) {
    val kind = remember(item.id, item.meta.mimeType, item.meta.originalName) {
        DocumentKindClassifier.classify(item)
    }

    when (kind) {
        DocumentPreviewKind.TEXT -> TextDocumentScreen(
            item = item,
            fileStore = fileStore,
            sessionManager = sessionManager,
            onToggleFavorite = onToggleFavorite,
            onShowInfo = onShowInfo,
            onExport = onExport,
            onRequestDelete = onRequestDelete,
            onBack = onBack
        )
        DocumentPreviewKind.PDF -> PdfDocumentScreen(
            item = item,
            fileStore = fileStore,
            sessionManager = sessionManager,
            onToggleFavorite = onToggleFavorite,
            onShowInfo = onShowInfo,
            onExport = onExport,
            onRequestDelete = onRequestDelete,
            onBack = onBack
        )
        DocumentPreviewKind.UNSUPPORTED -> UnsupportedFileScreen(
            item = item,
            onToggleFavorite = onToggleFavorite,
            onShowInfo = onShowInfo,
            onExport = onExport,
            onRequestDelete = onRequestDelete,
            onBack = onBack
        )
    }
}

@Composable
private fun TextDocumentScreen(
    item: VaultItem,
    fileStore: VaultFileStore,
    sessionManager: VaultSessionManager,
    onToggleFavorite: () -> Unit,
    onShowInfo: () -> Unit,
    onExport: () -> Unit,
    onRequestDelete: () -> Unit,
    onBack: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    var loadState by remember(item.id) { mutableStateOf<TextLoadResult?>(null) }
    var useMonospace by remember { mutableStateOf(true) }
    var fontSizeSp by remember { mutableFloatStateOf(14f) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    LaunchedEffect(item.id) {
        loadState = DocumentKindClassifier.loadTextInMemory(item, fileStore, sessionManager)
    }

    DisposableEffect(item.id) {
        onDispose {
            loadState = null
            searchQuery = ""
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        DocumentTopBar(
            title = item.meta.originalName,
            isFavorite = item.meta.isFavorite,
            extraActions = {
                IconButton(onClick = {
                    searchOpen = !searchOpen
                    if (!searchOpen) searchQuery = ""
                }) {
                    Icon(Icons.Rounded.Search, stringResource(R.string.vault_search_cd), tint = colors.textSecondary)
                }
            },
            onBack = onBack,
            onToggleFavorite = onToggleFavorite,
            onShowInfo = onShowInfo,
            onExport = onExport,
            onRequestDelete = onRequestDelete
        )

        if (loadState is TextLoadResult.Success) {
            // Typography & font size control bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surface)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    onClick = { useMonospace = !useMonospace },
                    shape = RoundedCornerShape(6.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.divider)
                ) {
                    Text(
                        text = stringResource(if (useMonospace) R.string.viewer_font_mono else R.string.viewer_font_sans),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                Surface(
                    onClick = { fontSizeSp = (fontSizeSp - 2f).coerceAtLeast(11f) },
                    shape = RoundedCornerShape(6.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.divider)
                ) {
                    Text(
                        text = stringResource(R.string.viewer_font_smaller),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                Surface(
                    onClick = { fontSizeSp = (fontSizeSp + 2f).coerceAtMost(24f) },
                    shape = RoundedCornerShape(6.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(1.dp, colors.divider)
                ) {
                    Text(
                        text = stringResource(R.string.viewer_font_larger),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }

        if (searchOpen && loadState is TextLoadResult.Success) {
            val content = (loadState as TextLoadResult.Success).content
            val matchCount = remember(content, searchQuery) {
                countMatches(content, searchQuery)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(stringResource(R.string.viewer_text_search_placeholder)) },
                    singleLine = true,
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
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
                    modifier = Modifier.weight(1f)
                )
                if (searchQuery.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.viewer_text_matches, matchCount),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                }
            }
        }

        HorizontalDivider(color = colors.divider)

        when (val result = loadState) {
            null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = colors.textPrimary, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                }
            }
            is TextLoadResult.TooLarge -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = stringResource(R.string.viewer_text_too_large_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.viewer_text_too_large_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Button(
                        onClick = onExport,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.textPrimary,
                            contentColor = colors.background
                        )
                    ) {
                        Text(stringResource(R.string.viewer_export_saf))
                    }
                }
            }
            is TextLoadResult.Failed -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = stringResource(R.string.viewer_load_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary
                    )
                }
            }
            is TextLoadResult.Success -> {
                val annotated = remember(result.content, searchQuery, colors.textPrimary, colors.background) {
                    highlightText(
                        content = result.content,
                        query = searchQuery,
                        highlightBg = colors.textPrimary,
                        highlightFg = colors.background
                    )
                }
                SelectionContainer {
                    Text(
                        text = annotated,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = if (useMonospace) FontFamily.Monospace else FontFamily.SansSerif,
                            fontSize = fontSizeSp.sp,
                            lineHeight = (fontSizeSp * 1.45f).sp
                        ),
                        color = colors.textPrimary,
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PdfDocumentScreen(
    item: VaultItem,
    fileStore: VaultFileStore,
    sessionManager: VaultSessionManager,
    onToggleFavorite: () -> Unit,
    onShowInfo: () -> Unit,
    onExport: () -> Unit,
    onRequestDelete: () -> Unit,
    onBack: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    var pdfSession by remember(item.id) { mutableStateOf<PdfTempSession?>(null) }
    var loadFailed by remember(item.id) { mutableStateOf(false) }

    LaunchedEffect(item.id) {
        val opened = try {
            PdfTempSession.open(item, fileStore, sessionManager)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (_: Throwable) {
            null
        }
        if (opened == null) {
            loadFailed = true
        } else {
            pdfSession = opened
        }
    }

    DisposableEffect(item.id) {
        onDispose {
            pdfSession?.close()
            pdfSession = null
        }
    }

    val listState = rememberLazyListState()
    val currentPage by remember {
        derivedStateOf { listState.firstVisibleItemIndex + 1 }
    }

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    val screenWidthPx = with(LocalDensity.current) {
        (LocalConfiguration.current.screenWidthDp.dp - 24.dp).roundToPx().coerceIn(360, 1800)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        DocumentTopBar(
            title = item.meta.originalName,
            subtitle = pdfSession?.let {
                stringResource(R.string.viewer_pdf_page_counter, currentPage.coerceAtMost(it.pageCount), it.pageCount)
            },
            isFavorite = item.meta.isFavorite,
            onBack = onBack,
            onToggleFavorite = onToggleFavorite,
            onShowInfo = onShowInfo,
            onExport = onExport,
            onRequestDelete = onRequestDelete
        )
        HorizontalDivider(color = colors.divider)

        when {
            loadFailed -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = stringResource(R.string.viewer_pdf_load_failed),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    OutlinedButton(
                        onClick = onExport,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.divider)
                    ) {
                        Text(stringResource(R.string.viewer_export_saf), color = colors.textPrimary)
                    }
                }
            }
            pdfSession == null -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = colors.textPrimary, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                }
            }
            else -> {
                val activeSession = pdfSession!!
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { containerSize = it }
                        .pointerInput(activeSession) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextScale = (scale * zoom).coerceIn(1f, 3f)
                                if (nextScale <= 1.01f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    val maxX = (containerSize.width * (nextScale - 1f)) / 2f
                                    val maxY = (containerSize.height * (nextScale - 1f)) / 2f
                                    scale = nextScale
                                    offset = Offset(
                                        x = (offset.x + pan.x).coerceIn(-maxX, maxX),
                                        y = (offset.y + pan.y).coerceIn(-maxY, maxY)
                                    )
                                }
                            }
                        }
                ) {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offset.x
                                translationY = offset.y
                            }
                    ) {
                        items(activeSession.pageCount, key = { it }) { pageIndex ->
                            PdfPageCard(
                                session = activeSession,
                                pageIndex = pageIndex,
                                targetWidthPx = screenWidthPx
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPageCard(
    session: PdfTempSession,
    pageIndex: Int,
    targetWidthPx: Int
) {
    val colors = LocalMetricPadColors.current
    var bitmap by remember(session, pageIndex, targetWidthPx) {
        mutableStateOf(session.getCachedPage(pageIndex, targetWidthPx))
    }
    LaunchedEffect(session, pageIndex, targetWidthPx) {
        if (bitmap == null) {
            bitmap = session.renderPage(pageIndex, targetWidthPx)
        }
    }

    Surface(
        shape = RoundedCornerShape(6.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, colors.divider),
        modifier = Modifier.fillMaxWidth()
    ) {
        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.71f),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = colors.textSecondary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
fun UnsupportedFileScreen(
    item: VaultItem,
    onToggleFavorite: () -> Unit,
    onShowInfo: () -> Unit,
    onExport: () -> Unit,
    onRequestDelete: () -> Unit,
    onBack: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        DocumentTopBar(
            title = item.meta.originalName,
            isFavorite = item.meta.isFavorite,
            onBack = onBack,
            onToggleFavorite = onToggleFavorite,
            onShowInfo = onShowInfo,
            onExport = onExport,
            onRequestDelete = onRequestDelete
        )
        HorizontalDivider(color = colors.divider)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colors.surfaceElevated,
                border = BorderStroke(1.dp, colors.divider),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Description,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(40.dp)
                    )
                    Text(
                        text = stringResource(R.string.viewer_unsupported_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                    Text(
                        text = item.meta.originalName,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${item.meta.mimeType} · ${VaultFormatters.formatByteSize(item.meta.sizeBytes)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary
                    )
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr
                    ) {
                        Text(
                            text = "${stringResource(R.string.details_sha256_label)}: ${item.meta.sha256Hex.take(16)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textSecondary
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.viewer_unsupported_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = onExport,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.textPrimary,
                            contentColor = colors.background
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.viewer_export_saf))
                    }
                    OutlinedButton(
                        onClick = onRequestDelete,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.destructive),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.vault_delete_action), color = colors.destructive)
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentTopBar(
    title: String,
    subtitle: String? = null,
    isFavorite: Boolean,
    extraActions: (@Composable () -> Unit)? = null,
    onBack: () -> Unit,
    onToggleFavorite: () -> Unit,
    onShowInfo: () -> Unit,
    onExport: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val colors = LocalMetricPadColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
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
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary
                )
            }
        }
        extraActions?.invoke()
        IconButton(onClick = onToggleFavorite) {
            Icon(
                imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                contentDescription = stringResource(R.string.vault_favorite_action),
                tint = colors.textPrimary
            )
        }
        IconButton(onClick = onShowInfo) {
            Icon(Icons.Rounded.Info, stringResource(R.string.viewer_info_cd), tint = colors.textPrimary)
        }
        IconButton(onClick = onExport) {
            Icon(Icons.Rounded.FileDownload, stringResource(R.string.vault_export_action), tint = colors.textPrimary)
        }
        IconButton(onClick = onRequestDelete) {
            Icon(Icons.Rounded.DeleteOutline, stringResource(R.string.vault_delete_action), tint = colors.destructive)
        }
    }
}

private fun countMatches(content: String, query: String): Int {
    if (query.isEmpty()) return 0
    var count = 0
    var idx = 0
    while (true) {
        val found = content.indexOf(query, startIndex = idx, ignoreCase = true)
        if (found < 0) break
        count++
        idx = found + query.length
    }
    return count
}

private fun highlightText(
    content: String,
    query: String,
    highlightBg: Color,
    highlightFg: Color
) = buildAnnotatedString {
    append(content)
    if (query.isEmpty()) return@buildAnnotatedString
    var idx = 0
    var highlighted = 0
    while (highlighted < 500) {
        val found = content.indexOf(query, startIndex = idx, ignoreCase = true)
        if (found < 0) break
        addStyle(
            style = SpanStyle(background = highlightBg, color = highlightFg),
            start = found,
            end = found + query.length
        )
        highlighted++
        idx = found + query.length
    }
}
