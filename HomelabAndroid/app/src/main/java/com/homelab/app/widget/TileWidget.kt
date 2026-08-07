package com.homelab.app.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.homelab.app.domain.model.DashboardState
import com.homelab.app.domain.model.DashboardTileKey
import com.homelab.app.domain.model.TileMetric
import com.homelab.app.domain.model.TileSeverity
import com.homelab.app.domain.model.TileStatus
import dagger.hilt.android.EntryPointAccessors

/**
 * One service, one widget, sized and placed on its own.
 *
 * ── Why these exist alongside the full-page widget ───────────────────────────────────────────
 * The full-page widget has to reconcile tiles that want very different shapes: the calendar wants
 * full width and seven rows, while Plex and Uptime Kuma are small cards of numbers. `buildRows()`
 * exists purely to paper over that mismatch. Placing them separately lets each be the size it
 * actually wants.
 *
 * ── They do not fetch ────────────────────────────────────────────────────────────────────────
 * Every widget here reads the *same* snapshot the full-page widget reads, written by the same two
 * workers. That is the whole reason this split is close to free: six widgets cost exactly the same
 * network traffic as one, because none of them fetch anything. The alternative — a worker per
 * widget — would multiply wakeups by six for no extra information, since the radio's power-up tail
 * is paid per wakeup, not per request.
 */
abstract class TileWidget(
    private val tileKey: DashboardTileKey,
    /** Fallback heading before a snapshot exists, when there is no tile to take a title from. */
    private val fallbackTitle: String,
    tileSizes: Set<DpSize> = METRIC_SIZES
) : GlanceAppWidget() {

    override val sizeMode = SizeMode.Responsive(tileSizes)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val entryPoint = runCatching {
            EntryPointAccessors.fromApplication(context.applicationContext, WidgetEntryPoint::class.java)
        }.getOrNull()

        val snapshot = runCatching { entryPoint?.dashboardSnapshotStore()?.load() }.getOrNull()

        provideContent {
            GlanceTheme {
                TileBodyCard(snapshot)
            }
        }
    }

    /**
     * Three layouts, chosen by the size the launcher settled on.
     *
     * The title lives *outside* the card, on the wallpaper, the way the full-page widget's header
     * does. That isn't only cosmetic: a heading inside the card costs ~20dp of the card's own
     * height, which is most of a one-cell-tall placement. Moving it out is what makes 2×1 and 1×1
     * worth offering at all.
     */
    @Composable
    private fun TileBodyCard(state: DashboardState?) {
        val tile = state?.tiles?.firstOrNull { it.key == tileKey }
        val size = LocalSize.current
        val oneCellTall = size.height <= SINGLE_ROW_MAX_HEIGHT
        val tooNarrowForLabels = size.width < LABELLED_MIN_WIDTH

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                // Keeps content clear of the LAUNCHER's rounded corners, which are not the card's.
                // Android 12+ clips a widget's content to a system corner radius — up to 28dp on
                // some launchers — so text sitting flush to the widget bounds loses its first
                // characters to the arc. The full-page widget never hit this because its outer
                // padding is 14dp; these tiles had none, and the title is the topmost, leftmost
                // thing in them. One-cell placements can afford less, and have no title to lose.
                .padding(if (oneCellTall) 4.dp else 12.dp)
                .clickable(actionRunCallback<RefreshWidgetAction>())
        ) {
            // No card behind the title — it reads as a label on the wallpaper rather than a UI
            // element, which is what makes these feel like part of the home screen rather than
            // six boxes stuck on it. Dropped entirely when there is only one row to give.
            if (!oneCellTall) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = tile?.title ?: fallbackTitle,
                        maxLines = 1,
                        style = TextStyle(
                            color = ColorProvider(Foreground),
                            fontSize = 14.sp(),
                            fontWeight = FontWeight.Medium
                        ),
                        modifier = GlanceModifier.defaultWeight()
                    )
                    // Sits where the full-page widget puts its age, and for the same reason: it is
                    // about the snapshot, not about any one number in it.
                    state?.takeIf { isStale(it.generatedAtMillis) }?.let {
                        Text(
                            text = relativeAge(it.generatedAtMillis),
                            style = TextStyle(color = ColorProvider(Warning), fontSize = 12.sp())
                        )
                    }
                }
                Spacer(GlanceModifier.size(4.dp))
            }

            Column(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(Card)
                    .cornerRadius(14.dp)
                    .padding(horizontal = 10.dp, vertical = if (oneCellTall) 6.dp else 10.dp)
            ) {
                when {
                    tile == null -> Text(
                        text = if (state == null) "Tap to load" else "Not set up",
                        maxLines = 1,
                        style = TextStyle(color = ColorProvider(Muted), fontSize = 15.sp())
                    )

                    // One cell tall: one figure, because that is all that fits and a card that
                    // scrolls five rows inside a 2×1 is worse than one that says the important
                    // thing. headlineMetric picks the one worth surfacing.
                    oneCellTall -> HeadlineRow(tile.status, showLabel = !tooNarrowForLabels)

                    else -> {
                        // LazyColumn for the same reason the full-page widget uses one: Glance's
                        // Column clips overflow silently, so a tile with one row too many for its
                        // placement would just lose it. Plex carries five rows once library totals
                        // land, in a card the user is free to resize down.
                        LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                            item {
                                // The Column is load-bearing, not decoration. TileBody emits one
                                // child PER metric or per calendar day, and a Glance `item` lays
                                // multiple children out stacked like a Box — so without this the
                                // calendar's seven day rows render on top of each other. Tiles with
                                // a single metric (Uptime Kuma) hide the bug completely.
                                Column(modifier = GlanceModifier.fillMaxWidth()) {
                                    TileBody(tile.status)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** The single-figure layout: label and value on one line, or just the value when very narrow. */
    @Composable
    private fun HeadlineRow(status: TileStatus, showLabel: Boolean) {
        val metric = (status as? TileStatus.Ready)?.let { headlineMetric(it.metrics) }

        if (metric == null) {
            // Calendar, unavailable, not-configured, or a tile with no metrics at all.
            Text(
                text = if (status is TileStatus.Ready) "–" else "Unavailable",
                maxLines = 1,
                style = TextStyle(color = ColorProvider(Muted), fontSize = 14.sp())
            )
            return
        }

        if (showLabel) {
            MetricRow(metric)
        } else {
            // 1×1: the value alone. The widget's own icon and placement are the label at this size,
            // and a truncated "Monito…" would be worse than none.
            Row(
                modifier = GlanceModifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = metric.value.toString() + (metric.suffix ?: ""),
                    maxLines = 1,
                    style = TextStyle(
                        color = ColorProvider(colorFor(metric.severity)),
                        fontSize = 20.sp(),
                        fontWeight = FontWeight.Bold
                    )
                )
            }
        }
    }

    companion object {
        /**
         * Three refresh cycles missed. Long enough that a single skipped run — which WorkManager
         * does routinely under Doze — doesn't cry wolf.
         */
        private const val STALE_AFTER_MS = 45L * 60L * 1_000L

        internal fun isStale(
            generatedAtMillis: Long,
            nowMillis: Long = System.currentTimeMillis()
        ): Boolean = nowMillis - generatedAtMillis > STALE_AFTER_MS

        /**
         * The one figure worth showing when there is only room for one.
         *
         * Worst severity wins, ties broken by the aggregator's own order. Not simply "the first
         * metric": on Transmission that would be `Active`, so a 1×1 would sit there reporting three
         * healthy torrents while two others were erroring. Surfacing the problem is the entire
         * premise of this app, and it matters most where there is least room.
         *
         * Where nothing is wrong this falls back to the first metric, which is the aggregator's own
         * idea of the headline — `Streams` for Plex, `Monitors up` for Uptime Kuma.
         */
        internal fun headlineMetric(metrics: List<TileMetric>): TileMetric? =
            metrics.minWithOrNull(compareBy { severityRank(it.severity) })

        /** Lower sorts first. GOOD and NEUTRAL rank equal — neither is a reason to look. */
        private fun severityRank(severity: TileSeverity): Int = when (severity) {
            TileSeverity.DANGER -> 0
            TileSeverity.WARNING -> 1
            TileSeverity.GOOD, TileSeverity.NEUTRAL -> 2
        }

        /**
         * At or below this height the card gets one row, so the title moves off and a single
         * figure is shown. Sized to the launcher's one-cell height rather than a round number.
         */
        private val SINGLE_ROW_MAX_HEIGHT = 60.dp

        /** Below this width a label and a value cannot share a line without truncating the label. */
        private val LABELLED_MIN_WIDTH = 100.dp

        /**
         * Small cards of numbers, 1×1 upwards.
         *
         * Declared smallest-first; the launcher picks the largest that fits. The two short entries
         * are what make 1×1 and 2×1 placements render as a deliberate one-figure card instead of a
         * full tile squashed into a cell it was never laid out for.
         */
        val METRIC_SIZES = setOf(
            DpSize(50.dp, 50.dp),
            DpSize(120.dp, 50.dp),
            DpSize(140.dp, 110.dp),
            DpSize(200.dp, 150.dp),
            DpSize(280.dp, 220.dp)
        )

        /** The calendar needs room for seven day rows and series names. */
        val CALENDAR_SIZES = setOf(
            DpSize(200.dp, 200.dp),
            DpSize(280.dp, 300.dp),
            DpSize(380.dp, 380.dp)
        )

        /**
         * Every widget class this app publishes. Used to fan an update out after a refresh, and to
         * decide whether any widget at all is still placed.
         */
        val ALL: List<() -> GlanceAppWidget> = listOf(
            { KinderDashWidget() },
            { CalendarWidget() },
            { UptimeWidget() },
            { PlexWidget() },
            { HomeAssistantWidget() },
            { NextcloudWidget() },
            { TransmissionWidget() }
        )

        /**
         * Pushes the current snapshot to every placed widget.
         *
         * Cheap regardless of how many are placed: `updateAll` on a widget with no instances is a
         * no-op, and none of them touch the network.
         */
        suspend fun updateAllWidgets(context: Context) {
            ALL.forEach { widget ->
                runCatching { widget().updateAll(context) }
            }
        }
    }
}

class CalendarWidget : TileWidget(DashboardTileKey.CALENDAR, "This week", TileWidget.CALENDAR_SIZES)
class UptimeWidget : TileWidget(DashboardTileKey.UPTIME_KUMA, "Uptime")
class PlexWidget : TileWidget(DashboardTileKey.PLEX, "Plex")
class HomeAssistantWidget : TileWidget(DashboardTileKey.HOME_ASSISTANT, "Home Assistant")
class NextcloudWidget : TileWidget(DashboardTileKey.NEXTCLOUD, "Nextcloud")
class TransmissionWidget : TileWidget(DashboardTileKey.TRANSMISSION, "Transmission")
