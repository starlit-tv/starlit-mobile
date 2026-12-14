package com.nuvio.app.features.player

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.MediaTrack
import com.google.android.gms.cast.TextTrackStyle
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.nuvio.app.core.ui.NuvioToastController
import kotlinx.coroutines.delay
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal fun replaceCastTrack(active: List<Long>, group: Set<Long>, choice: Long?): LongArray {
    require(choice == null || choice in group)
    return (active.filterNot { it in group } + listOfNotNull(choice)).distinct().toLongArray()
}

internal fun castSeekTarget(position: Long, delta: Long, duration: Long): Long {
    val end = duration.coerceAtLeast(0)
    val current = position.coerceIn(0, end)
    return current + delta.coerceIn(-current, end - current)
}

private fun clockLabel(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
}

private data class ReceiverState(
    val position: Long,
    val duration: Long,
    val playing: Boolean,
    val volume: Float?,
    val muted: Boolean,
    val tracks: List<MediaTrack>,
    val active: List<Long>,
    val fontScale: Float,
)

private fun snapshot(session: CastSession, client: RemoteMediaClient): ReceiverState {
    val status = client.mediaStatus
    val canSeek = status?.isMediaCommandSupported(MediaStatus.COMMAND_SEEK) == true && !client.isLiveStream
    val info = client.mediaInfo
    return ReceiverState(
        position = client.approximateStreamPosition.coerceAtLeast(0),
        duration = if (canSeek) client.streamDuration.coerceAtLeast(0) else 0,
        playing = client.isPlaying,
        volume = session.volume.toFloat().takeIf { it in 0f..1f },
        muted = session.isMute,
        tracks = info?.mediaTracks.orEmpty(),
        active = status?.activeTrackIds?.toList().orEmpty(),
        fontScale = info?.textTrackStyle?.fontScale?.takeIf { it in 0.5f..2f } ?: 1f,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CastRemoteController(
    session: CastSession,
    client: RemoteMediaClient,
    sourceUrl: String,
    isCurrent: () -> Boolean,
    disconnect: (Long) -> Unit,
) {
    val failure = stringResource(Res.string.player_cast_sender_load_failed)
    var state by remember(session, client, sourceUrl) {
        mutableStateOf(runCatching { snapshot(session, client) }.getOrNull())
    }
    val valid by rememberUpdatedState(isCurrent)
    val notifyFailure = { NuvioToastController.show(failure) }
    fun refresh() {
        state = runCatching { if (valid()) snapshot(session, client) else null }.getOrNull()
    }
    fun send(action: () -> Unit) {
        runCatching {
            check(valid())
            action()
        }.onFailure { notifyFailure() }
    }
    fun media(action: () -> com.google.android.gms.common.api.PendingResult<RemoteMediaClient.MediaChannelResult>) {
        send {
            action().setResultCallback { result ->
                if (!result.status.isSuccess) notifyFailure()
                refresh()
            }
        }
    }

    // Only poll while the controller is on screen. Dragging uses a local
    // preview, so remote updates cannot move the thumb under the finger.
    LaunchedEffect(session, client, sourceUrl) {
        while (true) {
            refresh()
            delay(750)
        }
    }
    val current = state
    if (current == null) {
        Text(failure)
        OutlinedButton(onClick = { send { disconnect(client.approximateStreamPosition) } }) {
            Text(stringResource(Res.string.player_cast_sender_stop))
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        session.castDevice?.friendlyName?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
        val duration = current.duration
        fun seek(position: Long) = media {
            client.seek(MediaSeekOptions.Builder().setPosition(position.coerceIn(0L, duration)).build())
        }
        if (duration > 0) {
            CastSlider(
                label = stringResource(Res.string.player_seek_position),
                value = (current.position.toDouble() / duration).toFloat().coerceIn(0f, 1f),
                caption = { clockLabel((duration * it.toDouble()).roundToLong()) + " / " + clockLabel(duration) },
                commit = { seek((duration * it.toDouble()).roundToLong()) },
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (duration > 0) OutlinedButton(onClick = {
                seek(castSeekTarget(current.position, -10_000, duration))
            }) { Text(stringResource(Res.string.compose_player_seek_delta_backward, 10)) }
            Button(onClick = { media { if (client.isPlaying) client.pause() else client.play() } }) {
                Text(stringResource(if (current.playing) Res.string.player_cast_sender_pause
                    else Res.string.player_cast_sender_resume))
            }
            if (duration > 0) OutlinedButton(onClick = {
                seek(castSeekTarget(current.position, 10_000, duration))
            }) { Text(stringResource(Res.string.compose_player_seek_delta_forward, 10)) }
        }
        current.volume?.let { volume ->
            CastSlider(
                label = stringResource(Res.string.compose_player_volume),
                value = volume,
                caption = { "${(it * 100).roundToInt()}%" },
                commit = { send { session.volume = it.toDouble() } },
            )
        }
        OutlinedButton(onClick = { send { session.setMute(!session.isMute) } }) {
            Text(stringResource(if (current.muted) Res.string.compose_player_muted
                else Res.string.remote_playback_mute))
        }
        for (type in listOf(MediaTrack.TYPE_AUDIO, MediaTrack.TYPE_TEXT)) {
            val tracks = current.tracks.filter { it.type == type }
            if (tracks.isEmpty()) continue
            val ids = tracks.map { it.id }.toSet()
            val subtitles = type == MediaTrack.TYPE_TEXT
            fun choose(id: Long?) = media {
                val active = client.mediaStatus?.activeTrackIds?.toList().orEmpty()
                client.setActiveMediaTracks(replaceCastTrack(active, ids, id))
            }
            Text(stringResource(if (subtitles) Res.string.compose_player_subtitles
                else Res.string.compose_player_audio_tracks))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (subtitles) FilterChip(
                    selected = current.active.none { it in ids },
                    onClick = { choose(null) },
                    label = { Text(stringResource(Res.string.compose_action_off)) },
                )
                tracks.forEachIndexed { index, track ->
                    FilterChip(
                        selected = track.id in current.active,
                        onClick = { choose(track.id) },
                        label = {
                            Text(track.name?.takeIf { it.isNotBlank() } ?: track.language
                                ?: stringResource(Res.string.compose_player_track_number, index + 1))
                        },
                    )
                }
            }
            if (subtitles && current.active.any { it in ids }) {
                CastSlider(
                    label = stringResource(Res.string.compose_player_font_size),
                    value = (current.fontScale - 0.5f) / 1.5f,
                    caption = { "${50 + (150 * it).roundToInt()}%" },
                    commit = { fraction ->
                        media {
                            val style = TextTrackStyle()
                            style.fontScale = 0.5f + 1.5f * fraction
                            client.setTextTrackStyle(style)
                        }
                    },
                )
            }
        }
        OutlinedButton(
            onClick = { send { disconnect(client.approximateStreamPosition.coerceAtLeast(0)) } },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(Res.string.player_cast_sender_stop))
        }
    }
}

@Composable
private fun CastSlider(
    label: String,
    value: Float,
    caption: (Float) -> String,
    commit: (Float) -> Unit,
) {
    var preview by remember { mutableStateOf<Float?>(null) }
    Text("$label  ${caption(preview ?: value)}", style = MaterialTheme.typography.labelLarge)
    Slider(
        value = preview ?: value,
        onValueChange = { preview = it },
        onValueChangeFinished = {
            preview?.let(commit)
            preview = null
        },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
    )
}
