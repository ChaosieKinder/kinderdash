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

/**
 * Grouped thousands, in the reader's locale — "20999" is a number you have to count, "20,999" is a
 * number you can read. Locale-aware because the separator is not a comma everywhere.
 *
 * Matters most on the figures that got big once the library totals landed: file counts and media
 * counts run to five and six digits.
 */
internal fun formatValue(value: Int): String =
    String.format(java.util.Locale.getDefault(), "%,d", value)

/**
 * Whether a suffix is a *unit* to be set small and raised, rather than part of the number.
 *
 * All-letters means a unit — GB, TB, MB. Everything else stays inline, and the two that matter are
 * deliberate: "%" is not conventionally raised, and "/20" in "20/20" is a denominator, not a unit —
 * raising it would turn a ratio into something that reads like a footnote marker.
 */
internal fun isRaisedUnit(suffix: String?): Boolean =
    !suffix.isNullOrEmpty() && suffix.all { it.isLetter() }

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

/**
 * A metric's number, with its unit set small and raised.
 *
 * Glance 1.1.1 has no styled-text span — `Text` takes a plain String, there is no AnnotatedString —
 * so a true superscript is not available. Two Texts aligned to their tops is the approximation that
 * reads correctly: the small one's top lines up with the big one's, which is where a superscript
 * sits. Aligning to the baseline instead would just look like a typo.
 */
@Composable
internal fun MetricValue(metric: TileMetric, valueSize: Int) {
    val color = ColorProvider(colorFor(metric.severity))
    val raised = isRaisedUnit(metric.suffix)

    Row(verticalAlignment = Alignment.Top) {
        Text(
            text = formatValue(metric.value) + if (raised) "" else metric.suffix.orEmpty(),
            maxLines = 1,
            style = TextStyle(color = color, fontSize = valueSize.sp(), fontWeight = FontWeight.Bold)
        )
        if (raised) {
            Text(
                text = metric.suffix.orEmpty(),
                maxLines = 1,
                // Roughly half the number's size, the usual proportion for a superscript.
                style = TextStyle(
                    color = color,
                    fontSize = (valueSize / 2).coerceAtLeast(9).sp(),
                    fontWeight = FontWeight.Bold
                )
            )
        }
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
            MetricValue(metric, valueSize = 22)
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
                    // Every series, no cap. There used to be a "+N more" after three, which was
                    // exactly backwards: the tile exists to show what has and hasn't downloaded, and
                    // a hidden row is precisely the one you can't check. The card scrolls, so a
                    // heavy night costs scrolling rather than information.
                    day.entries.forEach { entry -> CalendarEntryRow(entry) }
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
