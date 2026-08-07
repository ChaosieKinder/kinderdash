package com.homelab.app.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceModifier
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.homelab.app.domain.model.CalendarDay
import com.homelab.app.domain.model.CalendarEntry
import com.homelab.app.domain.model.DashboardTile
import com.homelab.app.domain.model.TileMetric
import com.homelab.app.domain.model.TileSeverity
import com.homelab.app.domain.model.TileStatus

/**
 * The tile rendering shared by every widget in this app.
 *
 * Extracted from KinderDashWidget when the per-service widgets landed. A tile has to look identical
 * whether it is one of six on the full-page widget or alone in a 2×2 — otherwise the two placements
 * drift apart and the small ones stop reading as the same product.
 */

// ── Palette ──────────────────────────────────────────────────────────────────────────────────
// Opaque cards on a transparent container: the widget floats on the wallpaper, but the numbers
// keep their contrast whatever is behind them.
internal val Surface = Color(0xFF15151A)
internal val Card = Color(0xFF20202A)
internal val Foreground = Color(0xFFE8E8F0)
internal val Muted = Color(0xFF9A9AAB)
internal val Good = Color(0xFF4ADE80)
internal val Warning = Color(0xFFFACC15)
internal val Danger = Color(0xFFF87171)

/** Past this, a season drop would push every other tile off the widget. */
internal const val MAX_SERIES_PER_DAY = 3

internal fun colorFor(severity: TileSeverity): Color = when (severity) {
    TileSeverity.DANGER -> Danger
    TileSeverity.WARNING -> Warning
    TileSeverity.GOOD -> Good
    TileSeverity.NEUTRAL -> Foreground
}

/** Glance's TextStyle wants TextUnit; keeps the call sites readable. */
internal fun Int.sp() = androidx.compose.ui.unit.TextUnit(
    this.toFloat(),
    androidx.compose.ui.unit.TextUnitType.Sp
)

@Composable
internal fun TileCard(tile: DashboardTile, modifier: GlanceModifier) {
    Column(
        modifier = modifier
            .background(Card)
            .cornerRadius(14.dp)
            .padding(10.dp)
    ) {
        Text(
            text = tile.title,
            maxLines = 1,
            style = TextStyle(
                color = ColorProvider(Muted),
                fontSize = 14.sp(),
                fontWeight = FontWeight.Medium
            )
        )
        Spacer(GlanceModifier.size(6.dp))
        TileBody(tile.status)
    }
}

/**
 * A tile's contents without the card around them.
 *
 * Separate from [TileCard] so a single-tile widget can own its own background and fill the whole
 * widget, rather than nesting a card inside a card.
 */
@Composable
internal fun TileBody(status: TileStatus) {
    when (status) {
        is TileStatus.Ready -> status.metrics.forEach { MetricRow(it) }
        is TileStatus.Calendar -> CalendarWeek(status.days)
        // Not an error — it just isn't set up. Say so quietly.
        is TileStatus.NotConfigured -> Text(
            text = "Not set up",
            style = TextStyle(color = ColorProvider(Muted), fontSize = 15.sp())
        )
        // Deliberately not red: unreachable is usually "phone is off the network", and colouring
        // that as danger trains the eye to ignore real danger.
        is TileStatus.Unavailable -> Text(
            text = "Unavailable",
            style = TextStyle(color = ColorProvider(Muted), fontSize = 15.sp())
        )
    }
}

@Composable
internal fun MetricRow(metric: TileMetric) {
    Column(modifier = GlanceModifier.fillMaxWidth()) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = metric.label,
                style = TextStyle(color = ColorProvider(Muted), fontSize = 15.sp()),
                modifier = GlanceModifier.defaultWeight()
            )
            Text(
                text = metric.value.toString() + (metric.suffix ?: ""),
                style = TextStyle(
                    color = ColorProvider(colorFor(metric.severity)),
                    fontSize = 22.sp(),
                    fontWeight = FontWeight.Bold
                )
            )
        }
        // Only where there is a real denominator. A bar implies "out of something", so drawing one
        // for a bare figure would invent a scale that doesn't exist.
        metric.percent?.let { pct ->
            Spacer(GlanceModifier.size(3.dp))
            LinearProgressIndicator(
                progress = pct / 100f,
                color = ColorProvider(colorFor(metric.severity)),
                backgroundColor = ColorProvider(Surface),
                modifier = GlanceModifier.fillMaxWidth()
            )
        }
    }
}

/**
 * A week of TV, one row per day, with the series airing that day.
 *
 * Vertical rather than seven columns because there is no horizontal scrolling to fall back on:
 * Glance 1.1.1 ships LazyColumn and LazyVerticalGrid only — RemoteViews has no horizontally
 * scrolling container — so a wide layout would have to fit the widget or be clipped. Listing
 * downwards also gives series names room to be readable, which columns never would.
 */
@Composable
internal fun CalendarWeek(days: List<CalendarDay>) {
    days.forEach { day ->
        Row(modifier = GlanceModifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text(
                text = day.label,
                maxLines = 1,
                style = TextStyle(
                    // The only marker for today, now that the label is a plain weekday name.
                    color = ColorProvider(if (day.isToday) Foreground else Muted),
                    fontSize = 14.sp(),
                    fontWeight = if (day.isToday) FontWeight.Bold else FontWeight.Normal
                ),
                modifier = GlanceModifier.width(38.dp)
            )

            Column(modifier = GlanceModifier.defaultWeight()) {
                if (day.entries.isEmpty()) {
                    Text(
                        text = "–",
                        style = TextStyle(color = ColorProvider(Muted), fontSize = 14.sp())
                    )
                } else {
                    day.entries.take(MAX_SERIES_PER_DAY).forEach { entry ->
                        CalendarEntryRow(entry)
                    }
                    val hidden = day.entries.size - MAX_SERIES_PER_DAY
                    if (hidden > 0) {
                        Text(
                            text = "+$hidden more",
                            style = TextStyle(color = ColorProvider(Muted), fontSize = 13.sp())
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun CalendarEntryRow(entry: CalendarEntry) {
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = if (entry.episodeCount > 1) "${entry.seriesTitle} ×${entry.episodeCount}"
                   else entry.seriesTitle,
            maxLines = 1,
            style = TextStyle(color = ColorProvider(Foreground), fontSize = 14.sp()),
            modifier = GlanceModifier.defaultWeight()
        )
        Text(
            // A tick when the whole night has landed; otherwise how much of it has, which is the
            // number you actually want mid-download.
            text = when {
                entry.allDownloaded -> "✓"
                entry.episodeCount == 1 -> "·"
                else -> "${entry.downloadedCount}/${entry.episodeCount}"
            },
            style = TextStyle(
                color = ColorProvider(if (entry.allDownloaded) Good else Warning),
                fontSize = 14.sp(),
                fontWeight = FontWeight.Bold
            )
        )
    }
}
