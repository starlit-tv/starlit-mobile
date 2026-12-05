package com.nuvio.app.features.player

import kotlin.test.Test
import kotlin.test.assertEquals

class IosPlayerBrightnessSessionTest {
    @Test
    fun restoresSystemBrightnessAndRecapturesItWhenPlayerReturns() {
        var screen = 0.4
        val session = IosPlayerBrightnessSession({ screen }, { screen = it })
        session.set(0.8)
        session.set(0.9)
        assertEquals(0.9, screen)
        session.restore()
        assertEquals(0.4, screen)
        screen = 0.2
        session.reapply()
        assertEquals(0.9, screen)
        session.restore()
        assertEquals(0.2, screen)
    }

    @Test
    fun untouchedBrightnessIsNeverRestoredOverSystemChanges() {
        var screen = 0.4
        val session = IosPlayerBrightnessSession({ screen }, { screen = it })
        screen = 0.6
        session.restore()
        session.reapply()
        assertEquals(0.6, screen)
    }
}
