package com.aegissoft.dolphyx.ui.screens

import android.annotation.SuppressLint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.aegissoft.dolphyx.R
import com.aegissoft.dolphyx.engine.media.RtspUrl
import com.aegissoft.dolphyx.ui.components.DolphyXCard
import com.aegissoft.dolphyx.ui.components.DolphyScreenHeader

private enum class PlayerPhase {
    IDLE,
    CONNECTING,
    BUFFERING,
    READY,
    ENDED,
    FAILED,
}

/**
 * In-app RTSP preview. The URL arrives as an opaque Base64 token validated by
 * [RtspUrl]; RTP is forced over TCP because most camera/NVR deployments do not
 * route UDP back to a phone on the LAN.
 */
@SuppressLint("UnsafeOptInUsageError")
@OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun PlayerScreen(
    token: String,
    onBack: () -> Unit,
) {
    val decoded = remember(token) { RtspUrl.decode(token) }
    val url = decoded.getOrNull()
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var phase by remember { mutableStateOf(PlayerPhase.IDLE) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var muted by remember { mutableStateOf(false) }

    val player = remember(url) {
        url?.let { streamUrl ->
            ExoPlayer.Builder(view.context).build().apply {
                val source = RtspMediaSource.Factory()
                    .setForceUseRtpTcp(true)
                    .setTimeoutMs(RTSP_TIMEOUT_MS)
                    .createMediaSource(MediaItem.fromUri(streamUrl))
                setMediaSource(source)
                prepare()
            }
        }
    }

    DisposableEffect(player) {
        if (player == null) {
            onDispose { }
        } else {
            val listener = object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    phase = when (state) {
                        Player.STATE_BUFFERING -> PlayerPhase.BUFFERING
                        Player.STATE_READY -> PlayerPhase.READY
                        Player.STATE_ENDED -> PlayerPhase.ENDED
                        Player.STATE_IDLE -> if (phase == PlayerPhase.FAILED) PlayerPhase.FAILED else PlayerPhase.CONNECTING
                        else -> phase
                    }
                    if (state == Player.STATE_READY) {
                        player.playWhenReady = true
                        errorText = null
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    phase = PlayerPhase.FAILED
                    errorText = error.errorCodeName
                }
            }
            player.addListener(listener)
            phase = PlayerPhase.CONNECTING
            onDispose {
                player.removeListener(listener)
                player.release()
            }
        }
    }

    DisposableEffect(Unit) {
        val previousKeepScreenOn = view.keepScreenOn
        view.keepScreenOn = true
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> player?.playWhenReady = true
                Lifecycle.Event.ON_STOP -> player?.playWhenReady = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            view.keepScreenOn = previousKeepScreenOn
        }
    }

    LaunchedEffect(muted, player) {
        player?.volume = if (muted) 0f else 1f
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DolphyScreenHeader(
            title = stringResource(R.string.player_title),
            subtitle = url?.let { RtspUrl.displayLabel(it) } ?: stringResource(R.string.player_subtitle),
            onBack = onBack,
        )

        if (url == null || player == null) {
            DolphyXCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LinkOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(28.dp),
                    )
                    Text(
                        text = stringResource(R.string.player_invalid),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            return@Column
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(Color.Black)
                .aspectRatio(16f / 9f),
            contentAlignment = Alignment.Center,
        ) {
            AndroidView(
                factory = { context ->
                    PlayerView(context).apply {
                        this.player = player
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        keepScreenOn = true
                    }
                },
                update = { playerView -> playerView.player = player },
                modifier = Modifier.fillMaxSize(),
            )

            if (phase == PlayerPhase.CONNECTING || phase == PlayerPhase.BUFFERING) {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.size(44.dp),
                )
            }

            if (phase == PlayerPhase.FAILED || phase == PlayerPhase.ENDED || errorText != null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LinkOff,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(34.dp),
                    )
                    Text(
                        text = errorText?.let {
                            stringResource(R.string.player_error, it)
                        } ?: stringResource(R.string.player_ended),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Surface(
            onClick = { muted = !muted },
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = if (muted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(if (muted) R.string.player_unmute else R.string.player_mute),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(start = 10.dp),
                )
            }
        }

        Text(
            text = when {
                errorText != null -> stringResource(R.string.player_error, errorText.orEmpty())
                phase == PlayerPhase.BUFFERING -> stringResource(R.string.player_buffering)
                phase == PlayerPhase.READY -> stringResource(R.string.player_live)
                phase == PlayerPhase.ENDED -> stringResource(R.string.player_ended)
                else -> stringResource(R.string.player_connecting)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private const val RTSP_TIMEOUT_MS = 15_000L
