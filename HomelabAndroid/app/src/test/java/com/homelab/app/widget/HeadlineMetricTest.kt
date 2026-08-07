package com.homelab.app.widget

import com.homelab.app.domain.model.TileMetric
import com.homelab.app.domain.model.TileSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Which figure a 1×1 or 2×1 tile shows, when it can only show one.
 *
 * The rule is worst-severity-first rather than first-listed, because first-listed would have a
 * small Transmission widget cheerfully reporting active torrents while others were erroring — the
 * exact failure this app exists to catch, hidden at the size where there is least room to notice it.
 */
class HeadlineMetricTest {

    private fun metric(label: String, value: Int, severity: TileSeverity) =
        TileMetric(label, value, severity)

    @Test
    fun `with nothing wrong, the first metric is the headline`() {
        // The aggregator's own ordering is the fallback: Streams is what Plex leads with.
        val metrics = listOf(
            metric("Streams", 2, TileSeverity.NEUTRAL),
            metric("Playing", 1, TileSeverity.NEUTRAL),
            metric("Movies", 1_284, TileSeverity.NEUTRAL)
        )

        assertEquals("Streams", TileWidget.headlineMetric(metrics)?.label)
    }

    @Test
    fun `a danger metric outranks an earlier neutral one`() {
        // Transmission: Active leads the tile, but Errors is the reason you'd glance at it.
        val metrics = listOf(
            metric("Active", 3, TileSeverity.NEUTRAL),
            metric("Torrents", 10, TileSeverity.NEUTRAL),
            metric("Errors", 2, TileSeverity.DANGER)
        )

        val headline = TileWidget.headlineMetric(metrics)

        assertEquals("Errors", headline?.label)
        assertEquals(2, headline?.value)
    }

    @Test
    fun `danger outranks warning`() {
        val metrics = listOf(
            metric("Unavailable", 5, TileSeverity.WARNING),
            metric("Errors", 1, TileSeverity.DANGER)
        )

        assertEquals("Errors", TileWidget.headlineMetric(metrics)?.label)
    }

    @Test
    fun `a warning outranks good and neutral`() {
        val metrics = listOf(
            metric("Lights on", 2, TileSeverity.NEUTRAL),
            metric("Entities", 300, TileSeverity.NEUTRAL),
            metric("Unavailable", 5, TileSeverity.WARNING)
        )

        assertEquals("Unavailable", TileWidget.headlineMetric(metrics)?.label)
    }

    @Test
    fun `good does not outrank neutral`() {
        // A GOOD metric is "nothing to see", exactly like NEUTRAL — it must not jump the queue and
        // displace the figure the tile leads with.
        val metrics = listOf(
            metric("Streams", 0, TileSeverity.NEUTRAL),
            metric("Errors", 0, TileSeverity.GOOD)
        )

        assertEquals("Streams", TileWidget.headlineMetric(metrics)?.label)
    }

    @Test
    fun `ties keep the aggregator's order`() {
        val metrics = listOf(
            metric("First", 1, TileSeverity.DANGER),
            metric("Second", 2, TileSeverity.DANGER)
        )

        assertEquals("First", TileWidget.headlineMetric(metrics)?.label)
    }

    @Test
    fun `a tile with no metrics has no headline`() {
        // Legitimate — TileStatus.Ready is allowed to carry an empty list.
        assertNull(TileWidget.headlineMetric(emptyList()))
    }

    @Test
    fun `uptime kuma surfaces its one row whatever its colour`() {
        // The uptime tile is a single metric whose severity varies; it must always be the headline.
        TileSeverity.entries.forEach { severity ->
            val metrics = listOf(metric("Monitors up", 20, severity))
            assertEquals("Monitors up", TileWidget.headlineMetric(metrics)?.label)
        }
    }
}
