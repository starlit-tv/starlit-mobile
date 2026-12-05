package com.nuvio.app.features.player.skip

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/** Small, player-lifetime cache. Closing a profile scope also rejects late writes. */
internal class MobileFingerprintCache {
    private data class Key(val fileIdentity: String, val tail: Boolean)
    private val lock = SynchronizedObject()
    private val windows = linkedMapOf<Key, MobileFingerprintWindow>()
    private var closed = false

    fun get(fileIdentity: String, tail: Boolean): MobileFingerprintWindow? = synchronized(lock) {
        if (closed) return@synchronized null
        val key = Key(fileIdentity, tail)
        windows.remove(key)?.also { windows[key] = it }
    }

    fun put(fileIdentity: String, tail: Boolean, window: MobileFingerprintWindow): Boolean = synchronized(lock) {
        if (closed) return@synchronized false
        val key = Key(fileIdentity, tail)
        windows.remove(key)
        windows[key] = window
        if (windows.size > 12) windows.remove(windows.keys.first())
        true
    }

    fun close() = synchronized(lock) {
        closed = true
        windows.clear()
    }
}
