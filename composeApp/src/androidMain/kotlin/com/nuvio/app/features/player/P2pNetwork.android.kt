package com.nuvio.app.features.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.features.p2p.P2pSettingsStorage
import com.nuvio.app.features.p2p.P2pTorrentProfile
import com.nuvio.app.features.settings.p2pProfileLabel
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

internal fun Context.isCostlyP2pNetwork(): Boolean {
    val manager = getSystemService(ConnectivityManager::class.java) ?: return true
    val caps = manager.getNetworkCapabilities(manager.activeNetwork) ?: return true
    return manager.isActiveNetworkMetered || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
}

@Composable
internal actual fun rememberCostlyP2pNetwork(): Boolean {
    val context = LocalContext.current.applicationContext
    val initial = remember(context) { context.isCostlyP2pNetwork() }
    val costly by produceState(initial, context) {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return@produceState
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (android.os.Build.VERSION.SDK_INT < 26) value = context.isCostlyP2pNetwork()
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                value = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                    !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            }

            override fun onLost(network: Network) {
                value = true
            }
        }
        try {
            manager.registerDefaultNetworkCallback(callback)
        } catch (_: RuntimeException) {
            value = true
            return@produceState
        }
        awaitDispose { manager.unregisterNetworkCallback(callback) }
    }
    return costly
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal actual fun MeteredPlaybackPrompt(onCancel: () -> Unit, onContinue: () -> Unit) {
    var selected by remember { mutableStateOf(P2pSettingsStorage.mobileProfile()) }
    DialogSurface(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        onDismissRequest = onCancel,
        title = stringResource(Res.string.settings_p2p_profile_title),
        message = stringResource(Res.string.p2p_metered_warning),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            P2pTorrentProfile.entries.forEach { profile ->
                FilterChip(
                    selected = selected == profile,
                    onClick = { selected = profile },
                    label = { Text(p2pProfileLabel(profile)) },
                )
            }
        }
        Text(stringResource(when (selected) {
            P2pTorrentProfile.SOFT -> Res.string.settings_p2p_profile_soft_description
            P2pTorrentProfile.BALANCED -> Res.string.settings_p2p_profile_balanced_description
            P2pTorrentProfile.FAST, P2pTorrentProfile.TURBO -> Res.string.settings_p2p_profile_fast_description
        }))
        DialogButtons {
            DialogButton(stringResource(Res.string.action_cancel), onCancel)
            DialogButton(
                text = stringResource(Res.string.action_continue),
                onClick = {
                    P2pSettingsStorage.saveMobileProfile(selected)
                    onContinue()
                },
                style = DialogButtonStyle.Primary,
            )
        }
    }
}
