package dev.metricpad.app.feature.vault.viewer

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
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
import androidx.media3.ui.PlayerView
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

private val PLAYBACK_SPEEDS = floatArrayOf(0.5f, 1f, 1.25f, 1.5f, 2f)

/**
 * Offline-only private video player backed strictly by Media3 ExoPlayer +
 * [EncryptedChunkDataSourceFactory]. Publishes zero MediaSession or lock-screen metadata
 * and writes zero decrypted temp files to disk.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoPlayerScreen(
    item: VaultItem,
    fileStore: VaultFileStore,
    sessionManager: VaultSessionManager,
    onToggleFavorite: () -> Unit,
    onShowInfo: () -> Unit,
    onExport: () -> Unit,
    onRequestDelete: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = LocalMetricPadColors.current
    val sessionState by sessionManager.sessionState.collectAsStateWithLifecycle()

    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var playbackError by remember { mutableStateOf(false) }
    var currentPosMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(item.meta.durationMs ?: 0L) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var speedIndex by remember { mutableIntStateOf(1) } // 1.0x
    var isMuted by remember { mutableStateOf(false) }
    var isLandscape by remember { mutableStateOf(false) }
    var hudVisible by remember { mutableStateOf(true) }

    val player = remember(item.id) {
        val factory = EncryptedChunkDataSourceFactory(fileStore, sessionManager)
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(factory))
            .setBandwidthMeter(dev.metricpad.app.core.media.OfflineBandwidthMeter)
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(VaultMediaUri.buildUri(item.id)))
                prepare()
                playWhenReady = true
            }
    }

    // Track ExoPlayer events
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                val dur = player.duration
                if (dur > 0L) durationMs = dur
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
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

    // Immediately pause & stop on background (ON_STOP) or vault lock.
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

    // Restore orientation on dispose
    DisposableEffect(context) {
        onDispose {
            context.findActivity()?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Poll playback position cleanly while playing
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

    // Auto-hide HUD during active playback
    LaunchedEffect(hudVisible, isPlaying, isScrubbing) {
        if (hudVisible && isPlaying && !isScrubbing) {
            delay(3_500L)
            hudVisible = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { hudVisible = !hudVisible }
    ) {
        if (playbackError) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.viewer_playback_error),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.textPrimary
                )
                OutlinedButton(
                    onClick = onExport,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.divider)
                ) {
                    Text(stringResource(R.string.viewer_export_saf), color = colors.textPrimary)
                }
            }
        } else {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                        this.player = player
                    }
                },
                update = { view ->
                    view.player = player
                    view.keepScreenOn = isPlaying
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        if (isBuffering && !playbackError) {
            CircularProgressIndicator(
                color = colors.textPrimary,
                strokeWidth = 2.dp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(30.dp)
            )
        }

        // Top HUD
        AnimatedVisibility(
            visible = hudVisible || playbackError,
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
                Text(
                    text = item.meta.originalName,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        imageVector = if (item.meta.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarOutline,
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

        // Center playback controls
        AnimatedVisibility(
            visible = hudVisible && !playbackError,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = {
                        val target = (player.currentPosition - 10_000L).coerceAtLeast(0L)
                        player.seekTo(target)
                        currentPosMs = target
                    },
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, colors.divider),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Replay10, stringResource(R.string.viewer_rewind_cd), tint = colors.textPrimary)
                    }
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
                    modifier = Modifier.size(60.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(
                                if (isPlaying) R.string.viewer_pause_cd else R.string.viewer_play_cd
                            ),
                            tint = Color.Black,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }

                Surface(
                    onClick = {
                        val maxDur = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                        val target = (player.currentPosition + 10_000L).coerceAtMost(maxDur)
                        player.seekTo(target)
                        currentPosMs = target
                    },
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.65f),
                    border = BorderStroke(1.dp, colors.divider),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Forward10, stringResource(R.string.viewer_forward_cd), tint = colors.textPrimary)
                    }
                }
            }
        }

        // Bottom HUD: seekbar, time, speed, mute, orientation toggle
        AnimatedVisibility(
            visible = hudVisible && !playbackError,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.76f))
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                val safeDuration = durationMs.coerceAtLeast(1L)
                val displayPosition = if (isScrubbing) (scrubFraction * safeDuration).toLong() else currentPosMs
                val sliderValue = if (isScrubbing) {
                    scrubFraction
                } else {
                    (currentPosMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
                }

                // Keep seekbar progression and elapsed/duration timestamps LTR in RTL locales.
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
                            val targetMs = (scrubFraction * safeDuration).toLong()
                            player.seekTo(targetMs)
                            currentPosMs = targetMs
                            isScrubbing = false
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = colors.textPrimary,
                            activeTrackColor = colors.textPrimary,
                            inactiveTrackColor = colors.divider
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr
                    ) {
                        Text(
                            text = "${VaultFormatters.formatDuration(displayPosition) ?: "00:00"} / ${VaultFormatters.formatDuration(durationMs) ?: "00:00"}",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textPrimary
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Surface(
                            onClick = {
                                speedIndex = (speedIndex + 1) % PLAYBACK_SPEEDS.size
                                player.setPlaybackSpeed(PLAYBACK_SPEEDS[speedIndex])
                            },
                            shape = RoundedCornerShape(6.dp),
                            color = colors.surfaceElevated,
                            border = BorderStroke(1.dp, colors.divider)
                        ) {
                            val speed = PLAYBACK_SPEEDS[speedIndex]
                            val label = if (speed == speed.toInt().toFloat()) "${speed.toInt()}x" else "${speed}x"
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textPrimary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                isMuted = !isMuted
                                player.volume = if (isMuted) 0f else 1f
                            }
                        ) {
                            Icon(
                                imageVector = if (isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = stringResource(
                                    if (isMuted) R.string.viewer_unmute_cd else R.string.viewer_mute_cd
                                ),
                                tint = colors.textPrimary
                            )
                        }

                        IconButton(
                            onClick = {
                                isLandscape = !isLandscape
                                context.findActivity()?.requestedOrientation = if (isLandscape) {
                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                } else {
                                    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ScreenRotation,
                                contentDescription = stringResource(R.string.viewer_fullscreen_cd),
                                tint = colors.textPrimary
                            )
                        }
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
