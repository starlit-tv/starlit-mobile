package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.NuvioActionSize
import com.nuvio.app.core.ui.NuvioCompactActionButton
import com.nuvio.app.core.ui.NuvioCompactActionTone
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioCheckboxColors
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CastReceiverPanel(
    consent: CastLoadConsent,
    mimeType: String?,
    hasRemoteMedia: Boolean,
    remotePlaying: Boolean,
    receiverButton: @Composable () -> Unit,
    onDisconnect: () -> Unit,
    onTogglePlayback: () -> Unit,
    onPlay: (String) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val colors = tokens.colors
    val connected = consent.receiverId != null
    val rightsEnabled = connected && !consent.loading
    val remoteActions: @Composable (Modifier) -> Unit = { modifier ->
        FlowRow(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
        ) {
            NuvioCompactActionButton(
                label = stringResource(Res.string.player_cast_sender_stop),
                icon = Icons.Rounded.LinkOff,
                tone = NuvioCompactActionTone.Secondary,
                size = NuvioActionSize.Small,
                onClick = onDisconnect,
            )
            NuvioCompactActionButton(
                label = stringResource(if (remotePlaying) Res.string.player_cast_sender_pause
                    else Res.string.player_cast_sender_resume),
                icon = if (remotePlaying) PlayerControlIcons.Pause else PlayerControlIcons.Play,
                enabled = hasRemoteMedia && !consent.loading,
                tone = NuvioCompactActionTone.Secondary,
                size = NuvioActionSize.Small,
                onClick = onTogglePlayback,
            )
        }
    }
    // One card holds the receiver: the Cast button and its state, then what can be done with it.
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .playerInfoPanel(tokens)
            .padding(NuvioTokens.Space.s12),
    ) {
        val inlineActions = maxWidth >= 460.dp
        val actionWidth = maxWidth * 0.55f
        Column(verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
            ) {
                Box(
                    modifier = Modifier
                        .size(NuvioTokens.Space.s48)
                        .clip(CircleShape)
                        .background(colors.textPrimary.copy(alpha = tokens.opacity.hover)),
                    contentAlignment = Alignment.Center,
                ) {
                    receiverButton()
                }
                if (connected) PlayerInfoDot(colors.success)
                Text(
                    text = stringResource(if (connected) Res.string.player_cast_sender_connected
                        else Res.string.player_cast_sender_connect),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                )
                if (connected && inlineActions) remoteActions(Modifier.widthIn(max = actionWidth))
            }
            if (connected && !inlineActions) remoteActions(Modifier)
            if (mimeType != null) Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(tokens.shapes.compactCard)
                    .toggleable(
                        value = consent.rightsConfirmed,
                        enabled = rightsEnabled,
                        role = Role.Checkbox,
                        onValueChange = { consent.rightsConfirmed = it },
                    )
                    .padding(end = NuvioTokens.Space.s8),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4),
            ) {
                Checkbox(
                    checked = consent.rightsConfirmed,
                    onCheckedChange = null,
                    enabled = rightsEnabled,
                    colors = nuvioCheckboxColors(),
                    modifier = Modifier.padding(NuvioTokens.Space.s12),
                )
                Text(
                    text = stringResource(Res.string.player_cast_sender_rights),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (rightsEnabled) colors.textSecondary else colors.textDisabled,
                )
            }
            if (connected && mimeType != null) DialogButton(
                text = stringResource(Res.string.player_cast_sender_play),
                modifier = Modifier.fillMaxWidth(),
                style = DialogButtonStyle.Primary,
                enabled = consent.rightsConfirmed,
                loading = consent.loading,
                onClick = { onPlay(mimeType) },
            )
        }
    }
}
