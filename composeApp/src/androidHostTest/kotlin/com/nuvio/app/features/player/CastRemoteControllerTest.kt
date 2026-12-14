package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CastRemoteControllerTest {
    @Test
    fun selectingOrDisablingCaptionsPreservesOtherTracks() {
        val subtitles = setOf(11L, 12L)
        val active = listOf(4L, 11L, 8L)
        assertContentEquals(longArrayOf(4, 8, 12), replaceCastTrack(active, subtitles, 12))
        assertContentEquals(longArrayOf(4, 8), replaceCastTrack(active, subtitles, null))
        assertFailsWith<IllegalArgumentException> { replaceCastTrack(active, subtitles, 7) }
    }

    @Test
    fun remoteSeekIsBoundedEvenAtTimelineEdges() {
        assertEquals(0L, castSeekTarget(100, -10_000, 30_000))
        assertEquals(30_000L, castSeekTarget(25_000, 10_000, 30_000))
        assertEquals(0L, castSeekTarget(500, 10_000, -1))
        assertEquals(Long.MAX_VALUE, castSeekTarget(Long.MAX_VALUE - 1, 10_000, Long.MAX_VALUE))
    }
}
