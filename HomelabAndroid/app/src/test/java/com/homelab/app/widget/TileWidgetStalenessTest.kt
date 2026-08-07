package com.homelab.app.widget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The single-tile widgets show their age only when it's worth showing.
 *
 * These cards are small enough that a permanent timestamp row costs a metric, so the age appears
 * only once refreshing has plausibly stopped working. The threshold has to be forgiving: WorkManager
 * routinely skips a run under Doze, and a widget that cries stale every time the phone sleeps is a
 * widget whose warning gets ignored.
 */
class TileWidgetStalenessTest {

    private val now = 1_000_000_000L
    private val minute = 60_000L

    @Test
    fun `a just-refreshed widget shows no age`() {
        assertFalse(TileWidget.isStale(now, nowMillis = now))
    }

    @Test
    fun `one missed refresh is not stale`() {
        // 15-minute cycle; a single skipped run under Doze is routine, not a fault.
        assertFalse(TileWidget.isStale(now - 20 * minute, nowMillis = now))
    }

    @Test
    fun `two missed refreshes are still not stale`() {
        assertFalse(TileWidget.isStale(now - 40 * minute, nowMillis = now))
    }

    @Test
    fun `three missed refreshes reads as stale`() {
        assertTrue(TileWidget.isStale(now - 50 * minute, nowMillis = now))
    }

    @Test
    fun `a snapshot from yesterday is stale`() {
        assertTrue(TileWidget.isStale(now - 24 * 60 * minute, nowMillis = now))
    }

    @Test
    fun `a never-written snapshot is stale rather than crashing`() {
        // generatedAtMillis defaults to 0 before anything has ever been stored.
        assertTrue(TileWidget.isStale(0L, nowMillis = now))
    }
}
