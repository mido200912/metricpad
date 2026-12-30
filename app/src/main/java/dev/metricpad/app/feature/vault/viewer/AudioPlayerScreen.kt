package dev.metricpad.app.feature.vault.viewer

import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import dev.metricpad.app.R
import dev.metricpad.app.core.media.EncryptedChunkDataSourceFactory
import dev.metricpad.app.core.media.VaultMediaUri
import dev.metricpad.app.core.storage.VaultFileStore
import dev.metricpad.app.core.storage.VaultItem
import dev.metricpad.app.core.storage.VaultSessionManager
import dev.metricpad.app.core.storage.VaultSessionState
import dev.metricpad.app.feature.vault.VaultFormatters
import dev.metricpad.app.ui.theme.LocalMetricPadColors
import kotlinx.coroutines.delay

private val AUDIO_SPEEDS = floatArrayOf(0.5f, 1f, 1.25f, 1.5f, 2f)

/**
 * Strictly in-app private audio player backed by Media3 ExoPlayer + [EncryptedChunkDataSourceFactory].
 * Publishes ZERO MediaSession, notification, or lock-screen metadata; pauses/releases on ON_STOP or lock.
 */
@OptIn(UnstableApi::class)
@Composable
fun AudioPlayerScreen(
    audioItems: List<VaultItem>,
    initialItemId: String,
    fileStore: VaultFileStore,
    sessionManager: VaultSessionManager,
    onToggleFavorite: (VaultItem) -> Unit,
    onShowInfo: (VaultItem) -> Unit,
    onExport: (VaultItem) -> Unit,
    onRequestDelete: (VaultItem) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = LocalMetricPadColors.current
    val sessionState by sessionManager.sessionState.collectAsStateWithLifecycle()

    if (audioItems.isEmpty()) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    var currentIndex by remember(initialItemId) {
        mutableIntStateOf(audioItems.indexOfFirst { it.id == initialItemId }.coerceAtLeast(0))
    }
    val safeIndex = currentIndex.coerceIn(0, (audioItems.size - 1).coerceAtLeast(0))
    val currentItem = audioItems[safeIndex]

    var isPlaying by remember { mutableStateOf(false) }
    var playbackError by remember(currentItem.id) { mutableStateOf(false) }
    var currentPosMs by remember(currentItem.id) { mutableLongStateOf(0L) }
    var durationMs by remember(currentItem.id) { mutableLongStateOf(currentItem.meta.durationMs ?: 0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var speedIndex by remember { mutableIntStateOf(1) }

    val player = remember {
        val factory = EncryptedChunkDataSourceFactory(fileStore, sessionManager)
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(factory))
            .setBandwidthMeter(dev.metricpad.app.core.media.OfflineBandwidthMeter)
            .build()
    }

    // Load current audio track into ExoPlayer whenever currentItem changes.
    LaunchedEffect(currentItem.id) {
        playbackError = false
        currentPosMs = 0L
        durationMs = currentItem.meta.durationMs ?: 0L
        player.setMediaItem(MediaItem.fromUri(VaultMediaUri.buildUri(currentItem.id)))
        player.setPlaybackSpeed(AUDIO_SPEEDS[speedIndex])
        player.prepare()
        player.playWhenReady = true
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val dur = player.duration
                if (dur > 0L) durationMs = dur
            }

            override fun onPlayerError(error: PlaybackException) {
                isPlaying = false
                playbackError = true
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.stop()
            player.release()
        }
    }

    // Strict background & lock cleanup
    DisposableEffect(lifecycleOwner, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                player.pause()
                player.stop()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(sessionState) {
        if (sessionState is VaultSessionState.Locked) {
            player.pause()
            player.stop()
            player.clearMediaItems()
        }
    }

    LaunchedEffect(player, isPlaying, isScrubbing) {
        while (true) {
            if (!isScrubbing) {
                currentPosMs = player.currentPosition.coerceAtLeast(0L)
                val dur = player.duration
                if (dur > 0L) durationMs = dur
            }
            delay(250L)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top bar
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
            Text(
                text = stringResource(R.string.vault_filter_audio),
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { onToggleFavorite(currentItem) }) {
                Icon(
                    imageVector = if (currentItem.meta.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
                    contentDescription = stringResource(R.string.vault_favorite_action),
                    tint = colors.textPrimary
                )
            }
            IconButton(onClick = { onShowInfo(currentItem) }) {
                Icon(Icons.Rounded.Info, stringResource(R.string.viewer_info_cd), tint = colors.textPrimary)
            }
            IconButton(onClick = { onExport(currentItem) }) {
                Icon(Icons.Rounded.FileDownload, stringResource(R.string.vault_export_action), tint = colors.textPrimary)
            }
            IconButton(onClick = { onRequestDelete(currentItem) }) {
                Icon(Icons.Rounded.DeleteOutline, stringResource(R.string.vault_delete_action), tint = colors.destructive)
            }
        }
        HorizontalDivider(color = colors.divider)

        // Centered monochrome player body
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = colors.surfaceElevated,
                border = BorderStroke(1.dp, colors.divider),
                modifier = Modifier.size(152.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(56.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = currentItem.meta.originalName,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = buildString {
                    append(VaultFormatters.formatByteSize(currentItem.meta.sizeBytes))
                    if (audioItems.size > 1) {
                        append(" · ${safeIndex + 1} / ${audioItems.size}")
                    }
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary
            )

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.viewer_audio_privacy_caption),
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
                textAlign = TextAlign.Center
            )

            if (playbackError) {
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.viewer_playback_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.destructive
                )
            }

            Spacer(modifier = Modifier.height(28.dp))

            // Seekbar
            val safeDuration = durationMs.coerceAtLeast(1L)
            val displayPosition = if (isScrubbing) (scrubFraction * safeDuration).toLong() else currentPosMs
            val sliderValue = if (isScrubbing) {
                scrubFraction
            } else {
                (currentPosMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
            }

            // Keep audio timeline scrubbing and timestamps LTR in RTL locales.
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr
            ) {
                Slider(
                    value = sliderValue,
                    onValueChange = { fraction ->
                        isScrubbing = true
                        scrubFraction = fraction
                    },
                    onValueChangeFinished = {
                        val target = (scrubFraction * safeDuration).toLong()
                        player.seekTo(target)
                        currentPosMs = target
                        isScrubbing = false
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = colors.textPrimary,
                        activeTrackColor = colors.textPrimary,
                        inactiveTrackColor = colors.divider
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = VaultFormatters.formatDuration(displayPosition) ?: "00:00",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                    Text(
                        text = VaultFormatters.formatDuration(durationMs) ?: "00:00",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Transport controls: Prev, -10s, Play/Pause, +10s, Next
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    enabled = safeIndex > 0,
                    onClick = { currentIndex = (safeIndex - 1).coerceAtLeast(0) }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = stringResource(R.string.viewer_previous_cd),
                        tint = if (safeIndex > 0) colors.textPrimary else colors.textSecondary.copy(alpha = 0.35f)
                    )
                }

                IconButton(
                    onClick = {
                        val target = (player.currentPosition - 10_000L).coerceAtLeast(0L)
                        player.seekTo(target)
                        currentPosMs = target
                    }
                ) {
                    Icon(Icons.Rounded.Replay10, stringResource(R.string.viewer_rewind_cd), tint = colors.textPrimary)
                }

                Surface(
                    onClick = {
                        if (player.playbackState == Player.STATE_ENDED) {
                            player.seekTo(0L)
                            player.play()
                        } else if (player.isPlaying) {
                            player.pause()
                        } else {
                            player.play()
                        }
                    },
                    shape = CircleShape,
                    color = colors.textPrimary,
                    modifier = Modifier.size(62.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(
                                if (isPlaying) R.string.viewer_pause_cd else R.string.viewer_play_cd
                            ),
                            tint = colors.background,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }

                IconButton(
                    onClick = {
                        val maxDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                        val target = (player.currentPosition + 10_000L).coerceAtMost(maxDur)
                        player.seekTo(target)
                        currentPosMs = target
                    }
                ) {
                    Icon(Icons.Rounded.Forward10, stringResource(R.string.viewer_forward_cd), tint = colors.textPrimary)
                }

                IconButton(
                    enabled = safeIndex < audioItems.lastIndex,
                    onClick = { currentIndex = (safeIndex + 1).coerceAtMost(audioItems.lastIndex) }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = stringResource(R.string.viewer_next_cd),
                        tint = if (safeIndex < audioItems.lastIndex) colors.textPrimary else colors.textSecondary.copy(alpha = 0.35f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Playback speed chip
            Surface(
                onClick = {
                    speedIndex = (speedIndex + 1) % AUDIO_SPEEDS.size
                    player.setPlaybackSpeed(AUDIO_SPEEDS[speedIndex])
                },
                shape = RoundedCornerShape(8.dp),
                color = colors.surfaceElevated,
                border = BorderStroke(1.dp, colors.divider)
            ) {
                val speed = AUDIO_SPEEDS[speedIndex]
                val label = if (speed == speed.toInt().toFloat()) "${speed.toInt()}x" else "${speed}x"
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
    }
}
