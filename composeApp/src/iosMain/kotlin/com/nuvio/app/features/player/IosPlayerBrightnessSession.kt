package com.nuvio.app.features.player

// Screen brightness is global; only own it while the player is in the foreground.
internal class IosPlayerBrightnessSession(
    private val read: () -> Double,
    private val write: (Double) -> Unit,
) {
    private var original: Double? = null
    private var last: Double? = null

    fun set(value: Double) {
        if (original == null) original = read()
        last = value
        write(value)
    }

    fun restore() {
        val value = original ?: return
        original = null
        write(value)
    }

    fun reapply() {
        last?.let(::set)
    }
}
