package com.nuvio.app.features.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.network.NetworkCondition
import com.nuvio.app.core.network.NetworkStatusRepository
import com.nuvio.app.core.ui.DialogHint
import com.nuvio.app.core.ui.NuvioActionSize
import com.nuvio.app.core.ui.NuvioCompactActionButton
import com.nuvio.app.core.ui.NuvioCompactActionTone
import com.nuvio.app.core.ui.NuvioIconActionButton
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/**
 * Deliberately contains no source URL, CDN token, local path, addon headers or
 * account information. Unknown metrics are shown as unavailable rather than
 * guessed from resolution or buffer progress.
 */
internal data class SafePlaybackMetrics(
    val phase: SafePlaybackPhase,
    val resolution: String,
    val positionSeconds: Long,
    val durationSeconds: Long?,
    val bufferAheadSeconds: Long,
    val playbackSpeed: Float?,
    val decoderMode: PlaybackDecoderMode,
)

internal enum class SafePlaybackPhase { Buffering, Playing, PausedOrIdle, Ended }

internal fun PlayerPlaybackSnapshot.safePlaybackMetrics(): SafePlaybackMetrics {
    val phase = when {
        isEnded -> SafePlaybackPhase.Ended
        isLoading -> SafePlaybackPhase.Buffering
        isPlaying -> SafePlaybackPhase.Playing
        else -> SafePlaybackPhase.PausedOrIdle
    }
    val resolution = if (videoWidth in 1..16384 && videoHeight in 1..16384)
        "${videoWidth} × ${videoHeight}" else "Unavailable"
    val position = positionMs.coerceAtLeast(0L)
    val bufferAhead = (bufferedPositionMs.coerceAtLeast(0L) - position).coerceAtLeast(0L)
    return SafePlaybackMetrics(
        phase = phase,
        resolution = resolution,
        positionSeconds = position / 1_000L,
        durationSeconds = durationMs.takeIf { it > 0L }?.div(1_000L),
        bufferAheadSeconds = bufferAhead / 1_000L,
        playbackSpeed = measuredPlaybackSpeed?.takeIf { it.isFinite() && it in 0.1f..8f },
        decoderMode = decoderMode,
    )
}

/** Observed buffering episodes while the panel is open, including seek buffers. */
internal class PlaybackDiagnosticsSession {
    private var started = false
    private var loading = true
    var rebufferEvents = 0
        private set

    fun update(snapshot: PlayerPlaybackSnapshot): Int {
        if (started && snapshot.isLoading && !loading && !snapshot.isEnded) {
            rebufferEvents = (rebufferEvents + 1).coerceAtMost(1_000_000)
        }
        if (snapshot.isPlaying && !snapshot.isLoading) started = true
        loading = snapshot.isLoading
        return rebufferEvents
    }
}

/** A strict, fixed-schema report. Never interpolate stream or platform log text. */
internal fun safeDiagnosticsReport(
    metrics: SafePlaybackMetrics,
    network: NetworkCondition,
    rebufferEvents: Int = 0,
): String = buildString {
    appendLine("Starlit playback diagnostics")
    appendLine("State: ${metrics.phase.name}")
    val resolution = metrics.resolution.takeIf { it.matches(Regex("[0-9]{1,5} × [0-9]{1,5}")) }
        ?: "Unavailable"
    appendLine("Resolution: $resolution")
    appendLine("Position seconds: ${metrics.positionSeconds}")
    appendLine("Duration seconds: ${metrics.durationSeconds?.toString() ?: "unavailable"}")
    appendLine("Buffered ahead seconds: ${metrics.bufferAheadSeconds}")
    appendLine("Playback speed: ${metrics.playbackSpeed ?: "unavailable"}")
    appendLine("Buffering events while diagnostics open (includes seeks): ${rebufferEvents.coerceIn(0, 1_000_000)}")
    appendLine("App network check: ${network.name}")
    appendLine("Source throughput: unavailable")
    appendLine("Decoder: ${metrics.decoderMode.name}")
}

/** One reading in the diagnostics grid. A muted value is one the player could not measure. */
private data class DiagnosticsMetric(
    val label: String,
    val value: String,
    val muted: Boolean = false,
    val statusColor: Color? = null,
)

@Composable
internal fun PlaybackDiagnosticsDialog(
    snapshot: PlayerPlaybackSnapshot,
    onDismiss: () -> Unit,
) {
    val data = snapshot.safePlaybackMetrics()
    val session = remember { PlaybackDiagnosticsSession() }
    var rebufferEvents by remember { mutableStateOf(0) }
    LaunchedEffect(snapshot) { rebufferEvents = session.update(snapshot) }
    val network by NetworkStatusRepository.uiState.collectAsState()
    val clipboard = LocalClipboardManager.current
    val colors = MaterialTheme.nuvio.colors
    val copiedLabel = stringResource(Res.string.player_diagnostics_copied)
    val copyLabel = stringResource(Res.string.player_diagnostics_copy)
    val unavailable = stringResource(Res.string.player_diagnostics_unavailable)
    val copyReport: () -> Unit = {
        clipboard.setText(AnnotatedString(safeDiagnosticsReport(data, network.condition, rebufferEvents)))
        NuvioToastController.show(copiedLabel)
    }
    val (phaseLabel, phaseColor) = when (data.phase) {
        SafePlaybackPhase.Playing -> Res.string.player_diagnostics_playing to colors.success
        SafePlaybackPhase.Buffering -> Res.string.player_diagnostics_buffering to colors.warning
        SafePlaybackPhase.PausedOrIdle -> Res.string.player_diagnostics_paused to colors.textMuted
        SafePlaybackPhase.Ended -> Res.string.player_diagnostics_ended to colors.textMuted
    }
    val (networkLabel, networkColor) = when (network.condition) {
        NetworkCondition.Online -> Res.string.player_diagnostics_network_online to colors.success
        NetworkCondition.NoInternet -> Res.string.player_diagnostics_network_offline to colors.danger
        NetworkCondition.ServersUnreachable -> Res.string.player_diagnostics_network_services to colors.warning
        NetworkCondition.Checking -> Res.string.player_diagnostics_network_checking to colors.textMuted
        NetworkCondition.Unknown -> Res.string.player_diagnostics_unavailable to colors.textMuted
    }
    val hasResolution = data.resolution != "Unavailable"
    // In three columns the rows read as video, then timeline, then network.
    val metrics = listOf(
        DiagnosticsMetric(
            label = stringResource(Res.string.player_diagnostics_resolution),
            value = if (hasResolution) data.resolution else unavailable,
            muted = !hasResolution,
        ),
        DiagnosticsMetric(
            label = stringResource(Res.string.player_diagnostics_decoder),
            value = when (data.decoderMode) {
                PlaybackDecoderMode.Hardware -> "Hardware"
                PlaybackDecoderMode.Software -> "Software"
                PlaybackDecoderMode.Unknown -> unavailable
            },
            muted = data.decoderMode == PlaybackDecoderMode.Unknown,
        ),
        DiagnosticsMetric(
            label = stringResource(Res.string.player_diagnostics_speed),
            value = data.playbackSpeed?.let { "${it}×" } ?: unavailable,
            muted = data.playbackSpeed == null,
        ),
        DiagnosticsMetric(
            label = stringResource(Res.string.player_diagnostics_position),
            value = formatPlaybackTime(data.positionSeconds * 1_000L) +
                (data.durationSeconds?.let { " / " + formatPlaybackTime(it * 1_000L) } ?: ""),
        ),
        DiagnosticsMetric(
            label = stringResource(Res.string.player_diagnostics_buffer),
            value = "${data.bufferAheadSeconds}s",
        ),
        DiagnosticsMetric(
            label = stringResource(Res.string.player_diagnostics_rebuffers),
            value = rebufferEvents.toString(),
        ),
        DiagnosticsMetric(
            label = stringResource(Res.string.player_diagnostics_network_status),
            value = stringResource(networkLabel),
            muted = network.condition == NetworkCondition.Unknown,
            statusColor = networkColor,
        ),
        DiagnosticsMetric(
            label = stringResource(Res.string.player_diagnostics_network),
            value = unavailable,
            muted = true,
        ),
    )
    PlayerInfoDialog(
        icon = PlayerControlIcons.Diagnostics,
        title = stringResource(Res.string.player_diagnostics_title),
        onDismiss = onDismiss,
        subtitle = { PlayerInfoStatus(text = stringResource(phaseLabel), color = phaseColor) },
        headerActions = { wide ->
            if (wide) {
                NuvioCompactActionButton(
                    label = copyLabel,
                    modifier = Modifier.widthIn(max = 200.dp),
                    icon = Icons.Rounded.ContentCopy,
                    onClick = copyReport,
                    tone = NuvioCompactActionTone.Secondary,
                    size = NuvioActionSize.Small,
                )
            } else {
                NuvioIconActionButton(
                    icon = Icons.Rounded.ContentCopy,
                    contentDescription = copyLabel,
                    onClick = copyReport,
                    tone = NuvioCompactActionTone.Secondary,
                    size = NuvioActionSize.Medium,
                )
            }
        },
    ) { wide ->
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Reserve enough space for the status dot and reading at the current text scale.
            val minTile = 132.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val gap = NuvioTokens.Space.s8
            val columns = when {
                wide && maxWidth >= minTile * 3 + gap * 2 -> 3
                maxWidth >= minTile * 2 + gap -> 2
                else -> 1
            }
            DiagnosticsGrid(metrics = metrics, columns = columns)
        }
        DialogHint(stringResource(Res.string.player_diagnostics_help))
    }
}

/** Tiles in rows of [columns]; tiles in a row share a height so their values line up. */
@Composable
private fun DiagnosticsGrid(metrics: List<DiagnosticsMetric>, columns: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8)) {
        metrics.chunked(columns).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
            ) {
                row.forEach { metric ->
                    DiagnosticsTile(metric, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsTile(metric: DiagnosticsMetric, modifier: Modifier = Modifier) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = modifier
            .semantics(mergeDescendants = true) {}
            .playerInfoPanel(tokens)
            .padding(horizontal = NuvioTokens.Space.s14, vertical = NuvioTokens.Space.s12),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = metric.label,
            modifier = Modifier.padding(bottom = NuvioTokens.Space.s6),
            style = MaterialTheme.typography.bodySmall,
            color = tokens.colors.textMuted,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            metric.statusColor?.let { PlayerInfoDot(it) }
            Text(
                text = metric.value,
                style = MaterialTheme.typography.titleMedium,
                color = if (metric.muted) tokens.colors.textMuted else tokens.colors.textPrimary,
            )
        }
    }
}
