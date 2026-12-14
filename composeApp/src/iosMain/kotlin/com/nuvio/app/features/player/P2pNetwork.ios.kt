package com.nuvio.app.features.player

import androidx.compose.runtime.Composable

@Composable
internal actual fun rememberCostlyP2pNetwork(): Boolean = false

@Composable
internal actual fun MeteredPlaybackPrompt(onCancel: () -> Unit, onContinue: () -> Unit) = Unit
