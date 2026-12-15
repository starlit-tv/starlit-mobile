package com.nuvio.app.features.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.nuvio.app.core.ui.NuvioActionSize
import com.nuvio.app.core.ui.NuvioCompactActionTone
import com.nuvio.app.core.ui.NuvioIconActionButton
import com.nuvio.app.core.ui.NuvioThemeTokens
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.SurfaceEdge
import com.nuvio.app.core.ui.nuvio
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import org.jetbrains.compose.resources.stringResource

/** Wide enough for three metric tiles side by side, still well inside a landscape phone. */
private val PlayerInfoDialogMaxWidth = 640.dp

/** Below this content width the dialog switches to its compact, portrait arrangement. */
private val PlayerInfoDialogWideWidth = 520.dp

/**
 * The frame shared by the player's information dialogs: an icon badge, title and
 * close button on top, then a body that scrolls on its own. The frame is bounded by
 * the window, so a landscape player never clips it, and it widens there so less of
 * the body has to scroll. [content] receives `true` when there is room for a wide
 * layout.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerInfoDialog(
    icon: ImageVector,
    title: String,
    onDismiss: () -> Unit,
    subtitle: (@Composable () -> Unit)? = null,
    headerActions: (@Composable RowScope.(wide: Boolean) -> Unit)? = null,
    content: @Composable ColumnScope.(wide: Boolean) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val colors = tokens.colors
    BasicAlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .widthIn(max = PlayerInfoDialogMaxWidth)
            .fillMaxWidth()
            .padding(horizontal = NuvioTokens.Space.s24, vertical = NuvioTokens.Space.s16),
    ) {
        BoxWithConstraints(contentAlignment = Alignment.Center) {
            val wide = maxWidth >= PlayerInfoDialogWideWidth
            val gutter = if (wide) NuvioTokens.Space.s24 else NuvioTokens.Space.s20
            val showBadge = maxWidth >= 360.dp
            val scroll = rememberScrollState()
            // Switching to the active receiver should reveal its first control.
            LaunchedEffect(title) { scroll.scrollTo(0) }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .semantics { paneTitle = title },
                shape = tokens.shapes.dialog,
                color = colors.surfaceDialog,
                contentColor = colors.textPrimary,
                border = BorderStroke(tokens.borders.thin, SurfaceEdge),
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = gutter,
                                end = gutter - NuvioTokens.Space.s4,
                                top = gutter - NuvioTokens.Space.s4,
                                bottom = NuvioTokens.Space.s14,
                            ),
                        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (showBadge) PlayerInfoBadge(icon = icon, tint = colors.accent)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s2),
                        ) {
                            Text(
                                text = title,
                                modifier = Modifier.semantics { heading() },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                            )
                            subtitle?.invoke()
                        }
                        headerActions?.invoke(this, wide)
                        NuvioIconActionButton(
                            icon = Icons.Rounded.Close,
                            contentDescription = stringResource(Res.string.action_close),
                            onClick = onDismiss,
                            tone = NuvioCompactActionTone.Secondary,
                            size = NuvioActionSize.Medium,
                        )
                    }
                    HorizontalDivider(color = colors.borderSubtle)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(scroll)
                            .padding(horizontal = gutter, vertical = NuvioTokens.Space.s16),
                        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
                    ) {
                        content(wide)
                    }
                }
            }
        }
    }
}

/** The tinted square that carries a dialog's or a card's icon. */
@Composable
internal fun PlayerInfoBadge(
    icon: ImageVector,
    tint: Color,
    size: Dp = NuvioTokens.Space.s40,
    iconSize: Dp = 22.dp,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(NuvioTokens.Radius.lg))
            .background(tint.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
    }
}

/** A small status dot followed by a short label, e.g. "● Playing". */
@Composable
internal fun PlayerInfoStatus(text: String, color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s6),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerInfoDot(color)
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.nuvio.colors.textSecondary,
        )
    }
}

@Composable
internal fun PlayerInfoDot(color: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(NuvioTokens.Space.s8).clip(CircleShape).background(color))
}

/**
 * The quiet rounded panel used for grouped content inside the player dialogs. A [tint]
 * washes the panel and outlines it in that color, for a status that is the answer.
 */
internal fun Modifier.playerInfoPanel(tokens: NuvioThemeTokens, tint: Color? = null): Modifier {
    val shape = tokens.shapes.compactCard
    return if (tint == null) {
        clip(shape).background(tokens.colors.textPrimary.copy(alpha = tokens.opacity.subtle))
    } else {
        clip(shape)
            .background(tint.copy(alpha = 0.08f))
            .border(tokens.borders.thin, tint.copy(alpha = 0.24f), shape)
    }
}
