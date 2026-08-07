package com.homelab.app.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Column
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

    @Composable
    private fun TileBodyCard(state: DashboardState?) {
        val tile = state?.tiles?.firstOrNull { it.key == tileKey }

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(Card)
                .cornerRadius(14.dp)
                .padding(10.dp)
                .clickable(actionRunCallback<RefreshWidgetAction>())
        ) {
            Text(
                text = tile?.title ?: fallbackTitle,
                maxLines = 1,
                style = TextStyle(
                    color = ColorProvider(Muted),
                    fontSize = 14.sp(),
                    fontWeight = FontWeight.Medium
                )
            )
            Spacer(GlanceModifier.size(6.dp))

            // LazyColumn for the same reason the full-page widget uses one: Glance's Column clips
            // overflow silently, so a tile with one row too many for its placement would just lose
            // it. Plex can carry five rows once library totals land, in a card the user is free to
            // resize down to 2×2.
            LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                item {
                    Column(modifier = GlanceModifier.fillMaxWidth()) {
                        if (tile == null) {
                            Text(
                                text = if (state == null) "Tap to load" else "Not set up",
                                style = TextStyle(color = ColorProvider(Muted), fontSize = 15.sp())
                            )
                        } else {
                            TileBody(tile.status)
                        }

                        // Only when something has gone wrong with refreshing. On a healthy widget
                        // the age is noise; on a frozen one it's the only clue, and these cards are
                        // too small to spend a permanent row on it.
                        state?.takeIf { isStale(it.generatedAtMillis) }?.let {
                            Spacer(GlanceModifier.size(4.dp))
                            Text(
                                text = relativeAge(it.generatedAtMillis),
                                style = TextStyle(color = ColorProvider(Warning), fontSize = 12.sp())
                            )
                        }
                    }
                }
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

        /** Small cards of numbers: 2×2 upwards. */
        val METRIC_SIZES = setOf(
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
