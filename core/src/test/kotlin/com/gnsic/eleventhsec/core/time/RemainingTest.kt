package com.gnsic.eleventhsec.core.time

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemainingTest {
    @Test
    fun restTakesAsLongAsTheAverageSoFar() {
        assertEquals(30_000L, remainingMs(elapsedMs = 10_000, fraction = 0.25f))
        assertEquals(10_000L, remainingMs(elapsedMs = 10_000, fraction = 0.5f))
        assertEquals(0L, remainingMs(elapsedMs = 10_000, fraction = 1f))
    }

    @Test
    fun earlyGuessesAreNotShown() {
        assertNull(remainingMs(elapsedMs = 500, fraction = 0.3f))
        assertNull(remainingMs(elapsedMs = 60_000, fraction = 0f))
        assertNull(remainingMs(elapsedMs = 60_000, fraction = 0.004f))
    }
}
