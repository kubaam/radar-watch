package com.ambry.radarwatch.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreshnessTest {
    @Test
    fun `a source that can say nothing new is asked every five minutes, others every hour`() {
        assertFalse(isRefreshDue(3 * 60_000L, "tag"))
        assertTrue(isRefreshDue(5 * 60_000L, "tag"))
        assertFalse(isRefreshDue(50 * 60_000L, null))
        assertTrue(isRefreshDue(70 * 60_000L, null))
    }

    @Test
    fun `data from the future are asked for again`() {
        assertTrue(isRefreshDue(-1, "tag"))
        assertTrue(isRefreshDue(-1, null))
    }
}
