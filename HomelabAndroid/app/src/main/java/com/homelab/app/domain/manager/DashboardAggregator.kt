package com.homelab.app.domain.manager

import com.homelab.app.data.repository.GrafanaRepository
import com.homelab.app.data.repository.HomeAssistantRepository
import com.homelab.app.data.repository.NextcloudRepository
import com.homelab.app.data.repository.TransmissionRepository
import com.homelab.app.data.repository.KomodoRepository
import com.homelab.app.data.repository.MediaArrRepository
import com.homelab.app.data.repository.PlexRepository
import com.homelab.app.data.repository.ServiceInstancesRepository
import com.homelab.app.data.repository.UptimeKumaRepository
import com.homelab.app.domain.model.CalendarDay
import com.homelab.app.domain.model.CalendarEntry
import com.homelab.app.domain.model.DashboardState
import com.homelab.app.domain.model.ServiceInstance
import com.homelab.app.domain.model.DashboardTile
import com.homelab.app.domain.model.DashboardTileKey
import com.homelab.app.domain.model.LibraryTally
import com.homelab.app.domain.model.NextcloudFacts
import com.homelab.app.domain.model.SlowFacts
import com.homelab.app.domain.model.TileMetric
import com.homelab.app.domain.model.TileSeverity
import com.homelab.app.domain.model.TileStatus
import com.homelab.app.util.Logger
import com.homelab.app.util.ServiceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fans in across the services that matter at a glance and reduces them to one [DashboardState].
 *
 * This is the piece upstream never had. Every `ui/<service>` screen owns its own state; nothing
 * combined them. The widget needs exactly one object, refreshed on a timer, so this is where that
 * happens.
 *
 * Three properties it has to hold, all of which follow from being on a refresh cycle rather than a
 * screen the user is looking at:
 *
 *  - **Cheap.** Every call here is a repository `getSummary()`-style path. The heavyweight
 *    `getDashboard()` calls exist for the detail screens and must never be used here. Mostly that
 *    means one request per tile; Plex is the exception, because library counts can only come from
 *    a per-section request, and it keeps them to the empty `X-Plex-Container-Size=0` form.
 *  - **Failure-isolated.** One dead service degrades one tile. A widget that goes blank because
 *    Plex is restarting is worse than useless, because it hides the services that *are* fine.
 *  - **Bounded.** Every tile is under a timeout, so a black-holed host can't leave the widget
 *    spinning until OkHttp's own timeouts expire in series.
 */
@Singleton
class DashboardAggregator @Inject constructor(
    private val serviceInstances: ServiceInstancesRepository,
    private val komodo: KomodoRepository,
    private val uptimeKuma: UptimeKumaRepository,
    private val plex: PlexRepository,
    private val mediaArr: MediaArrRepository,
    private val grafana: GrafanaRepository,
    private val homeAssistant: HomeAssistantRepository,
    private val nextcloud: NextcloudRepository,
    private val transmission: TransmissionRepository,

) {

    /**
     * The fast tier: everything that is worth a request every fifteen minutes.
     *
     * [slowFacts] supplies the figures that are not — they come from the daily tier's cache rather
     * than the network. Passed in rather than read from storage here so this stays a pure fan-in
     * over repositories, testable without a DataStore.
     */
    suspend fun load(nowMillis: Long, slowFacts: SlowFacts = SlowFacts()): DashboardState = coroutineScope {
        // Parallel: the slowest service sets the refresh time, not the sum of all of them.
        val tiles = listOf(
            // Calendar first: it's the tallest tile and the one most worth landing on.
            async { calendarTile() },
            async { uptimeKumaTile() },
            async { plexTile(slowFacts.plexLibraries) },
            async { homeAssistantTile() },
            async { nextcloudTile(slowFacts.nextcloud) },
            async { transmissionTile() }
        ).map { it.await() }

        val seerr = runCatching { serviceInstances.getPreferredInstance(ServiceType.JELLYSEERR) }
            .getOrNull()

        DashboardState(
            tiles = tiles,
            generatedAtMillis = nowMillis,
            seerrInstanceId = seerr?.id
        )
    }

    private suspend fun komodoTile(): DashboardTile =
        tile(DashboardTileKey.KOMODO, ServiceType.KOMODO) { instance ->
            // getDashboard(), not getSummary(): the lighter getSummary() omits `unhealthy`, which is
            // the single most important number on this widget.
            val containers = komodo.getDashboard(instance.id).containers
            listOf(
                TileMetric(
                    label = "Stopped",
                    value = containers.stopped,
                    severity = if (containers.stopped > 0) TileSeverity.WARNING else TileSeverity.GOOD
                ),
                TileMetric(
                    label = "Unhealthy",
                    value = containers.unhealthy,
                    severity = if (containers.unhealthy > 0) TileSeverity.DANGER else TileSeverity.GOOD
                )
            )
        }

    private suspend fun uptimeKumaTile(): DashboardTile =
        tile(DashboardTileKey.UPTIME_KUMA, ServiceType.UPTIME_KUMA) { instance ->
            val summary = uptimeKuma.getSummary(instance.id)
            val down = (summary.totalCount - summary.upCount).coerceAtLeast(0)
            listOf(
                TileMetric(
                    label = "Monitors up",
                    value = summary.upCount,
                    // One row, not two. "20/20" already states that nothing is down, so a separate
                    // "Down 0" was the same fact printed twice — and the zero row was the one the
                    // eye landed on. The colour carries what that row used to say.
                    //
                    // One down is a service to go and look at. Two or more is rarely two unrelated
                    // services: it's a host, a network, or the reverse proxy, so it's the case
                    // worth escalating to red.
                    severity = when (down) {
                        0 -> TileSeverity.GOOD
                        1 -> TileSeverity.WARNING
                        else -> TileSeverity.DANGER
                    },
                    percent = if (summary.totalCount > 0)
                        (summary.upCount * 100) / summary.totalCount else null,
                    suffix = "/${summary.totalCount}"
                )
            )
        }

    /**
     * Library totals only — Plex is now entirely slow-tier.
     *
     * The stream counts used to sit above these, which is what made this the one tile straddling
     * both tiers. They came off because a widget is a thing you glance at, not something you watch:
     * by the time a stream count is worth reading it has already changed, and three rows of zero
     * were crowding out the figures that actually earn their place. Dropping them takes Plex off
     * the fifteen-minute cycle altogether, so the fast tier is now four requests rather than five.
     */
    private suspend fun plexTile(libraries: List<LibraryTally>): DashboardTile =
        cachedTile(DashboardTileKey.PLEX, ServiceType.PLEX) {
            if (libraries.isEmpty()) {
                // Only before the first daily run lands; placement kicks one off immediately.
                TileStatus.Unavailable("Waiting for the first daily refresh")
            } else {
                TileStatus.Ready(
                    libraries.map { TileMetric(it.label, it.itemCount, TileSeverity.NEUTRAL) }
                )
            }
        }

    private suspend fun seerrTile(): DashboardTile =
        tile(DashboardTileKey.SEERR, ServiceType.JELLYSEERR) { instance ->
            val summary = mediaArr.getSeerrSummary(instance.id)
            listOf(
                TileMetric(
                    label = "Pending",
                    value = summary.pendingRequests,
                    // Something waiting on you, not something broken.
                    severity = if (summary.pendingRequests > 0) TileSeverity.WARNING else TileSeverity.GOOD
                )
            )
        }

    private suspend fun grafanaTile(): DashboardTile =
        tile(DashboardTileKey.GRAFANA, ServiceType.GRAFANA) { instance ->
            val summary = grafana.getSummary(instance.id)
            listOf(
                TileMetric(
                    label = "Firing",
                    value = summary.firingAlerts,
                    // A firing Grafana alert is something you configured to demand attention, so it
                    // gets the same weight as an unhealthy container rather than a softer warning.
                    severity = if (summary.firingAlerts > 0) TileSeverity.DANGER else TileSeverity.GOOD
                )
            )
        }

    private suspend fun homeAssistantTile(): DashboardTile =
        tile(DashboardTileKey.HOME_ASSISTANT, ServiceType.HOME_ASSISTANT) { instance ->
            val summary = homeAssistant.getSummary(instance.id)
            listOf(
                TileMetric("Lights on", summary.lightsOn, TileSeverity.NEUTRAL),
                TileMetric("Entities", summary.totalEntities, TileSeverity.NEUTRAL),
                TileMetric(
                    label = "Unavailable",
                    value = summary.unavailableEntities,
                    // An unavailable entity means an integration has stopped working — a real fault,
                    // but a routine one (a device asleep, a hub rebooting), so warning not danger.
                    severity = if (summary.unavailableEntities > 0) TileSeverity.WARNING else TileSeverity.GOOD
                )
            )
        }

    /**
     * Entirely slow-tier: a disk does not meaningfully change in fifteen minutes.
     *
     * The percentage is still computed *here* rather than cached, because it depends on the
     * hand-entered capacity on the instance — caching it would mean editing that number in settings
     * had no effect for a day.
     */
    private suspend fun nextcloudTile(facts: NextcloudFacts?): DashboardTile =
        cachedTile(DashboardTileKey.NEXTCLOUD, ServiceType.NEXTCLOUD) { instance ->
            if (facts == null) {
                // Only before the first daily run lands. Placement kicks one off immediately, so
                // this is a seconds-long window, not a day-long one.
                TileStatus.Unavailable("Waiting for the first daily refresh")
            } else {
                TileStatus.Ready(
                    buildList {
                        // serverinfo reports free bytes with no matching total, so the denominator
                        // has to be supplied by hand. usedPercentOrNull rejects impossible values.
                        usedPercentOrNull(freeGb = facts.freeSpaceGb, capacityGb = instance.storageCapacityGb)?.let { used ->
                            add(
                                TileMetric(
                                    label = "Storage",
                                    value = used,
                                    severity = when {
                                        used >= 90 -> TileSeverity.DANGER
                                        used >= 75 -> TileSeverity.WARNING
                                        else -> TileSeverity.GOOD
                                    },
                                    percent = used,
                                    suffix = "%"
                                )
                            )
                        }
                        add(TileMetric("Free", facts.freeSpaceGb, TileSeverity.NEUTRAL, suffix = "GB"))
                        add(TileMetric("Files", facts.numFiles.toInt(), TileSeverity.NEUTRAL))
                    }
                )
            }
        }

    private suspend fun transmissionTile(): DashboardTile =
        tile(DashboardTileKey.TRANSMISSION, ServiceType.TRANSMISSION) { instance ->
            val summary = transmission.getSummary(instance.id)
            listOf(
                TileMetric("Active", summary.activeTorrents, TileSeverity.NEUTRAL),
                TileMetric("Torrents", summary.totalTorrents, TileSeverity.NEUTRAL),
                TileMetric(
                    label = "Errors",
                    value = summary.erroredTorrents,
                    severity = if (summary.erroredTorrents > 0) TileSeverity.DANGER else TileSeverity.GOOD
                )
            )
        }

    /**
     * A week of TV: yesterday, today, and the next five days.
     *
     * Yesterday is included on purpose — the common question on waking is "did last night's episode
     * land?", which a today-onwards calendar cannot answer.
     */
    private suspend fun calendarTile(): DashboardTile =
        loadedTile(DashboardTileKey.CALENDAR, ServiceType.SONARR) { instance ->
            val zone = java.time.ZoneId.systemDefault()
            val today = java.time.LocalDate.now(zone)
            val format = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE

            // Over-fetch a day at each end. Sonarr's start/end are date-only and interpreted in UTC,
            // so an episode sitting just inside a local-midnight boundary can fall outside a range
            // that looks correct locally. Cheap insurance; bucketing discards the extras.
            val episodes = mediaArr.getCalendar(
                instance.id,
                startDate = today.minusDays(CALENDAR_DAYS_BEFORE + 1L).format(format),
                endDate = today.plusDays(CALENDAR_DAYS_AFTER + 1L).format(format)
            )
            TileStatus.Calendar(bucketCalendar(episodes, zone, today))
        }

    /**
     * Percentage of [capacityGb] in use given [freeGb], or null when no honest figure can be drawn.
     *
     * Rejected cases, all of which would otherwise render a confidently wrong bar:
     *  - **unset or non-positive** capacity — nothing to divide by;
     *  - **capacity below free space** — provably impossible, so the value is a typo or stale
     *    rather than a disk somehow more empty than it is large;
     *  - **negative free space** — defensive; a malformed response should not produce a bar.
     *
     * What this CANNOT catch is a capacity set too HIGH. With only free space to compare against,
     * an inflated total is arithmetically indistinguishable from a genuinely full disk and renders
     * as alarmingly near-full. That is inherent to deriving usage from free space alone, and is why
     * the settings field spells out that the number has to be right.
     */
    internal fun usedPercentOrNull(freeGb: Int, capacityGb: Int): Int? {
        if (capacityGb <= 0) return null
        if (freeGb < 0) return null
        if (freeGb > capacityGb) return null
        return (((capacityGb - freeGb).toDouble() / capacityGb) * 100).toInt().coerceIn(0, 100)
    }

    /**
     * Buckets episodes into [CALENDAR_DAYS_BEFORE]..[CALENDAR_DAYS_AFTER] around [today].
     *
     * `today` is a parameter rather than read from the clock so this is deterministic and can be
     * tested — the timezone handling below is the part most likely to be subtly wrong.
     */
    internal fun bucketCalendar(
        episodes: List<com.homelab.app.data.repository.CalendarEpisode>,
        zone: java.time.ZoneId,
        today: java.time.LocalDate
    ): List<CalendarDay> {
        // Bucket by the LOCAL date of each air time. airDateUtc for a late-evening US broadcast is
        // already the next day in UTC, so grouping on the raw timestamp's UTC date would shift half
        // the week's episodes onto the wrong column.
        val byDate = episodes.groupBy {
            java.time.Instant.ofEpochMilli(it.airsAtMillis).atZone(zone).toLocalDate()
        }

        return (-CALENDAR_DAYS_BEFORE..CALENDAR_DAYS_AFTER).map { offset ->
            val date = today.plusDays(offset.toLong())
            val forDay = byDate[date].orEmpty()
            CalendarDay(
                // Always the weekday name — "Today" as a label was redundant once the column is
                // highlighted, and it cost the reader the actual day.
                label = date.dayOfWeek.getDisplayName(
                    java.time.format.TextStyle.SHORT,
                    java.util.Locale.getDefault()
                ),
                total = forDay.size,
                downloaded = forDay.count { it.hasFile },
                isToday = offset == 0,
                entries = forDay
                    .groupBy { it.seriesTitle.ifBlank { it.episodeTitle } }
                    .map { (series, episodes) ->
                        CalendarEntry(
                            seriesTitle = series,
                            episodeCount = episodes.size,
                            downloadedCount = episodes.count { it.hasFile }
                        )
                    }
                    .sortedBy { it.seriesTitle }
            )
        }
    }

    /**
     * The daily tier: the figures that do not justify a request every fifteen minutes.
     *
     * [previous] is carried in so a failed run *keeps* the last good numbers instead of blanking
     * them. A day-old library count is right almost all of the time; an empty one never is. That
     * also makes the return value's [SlowFacts.generatedAtMillis] meaningful — it only advances
     * when something was actually refreshed, so the caller can tell a real run from a wasted one.
     */
    suspend fun loadSlowFacts(nowMillis: Long, previous: SlowFacts = SlowFacts()): SlowFacts =
        coroutineScope {
            val plexDef = async {
                slowValue(ServiceType.PLEX) { instance ->
                    plex.getLibraryTallies(instance.id).map { LibraryTally(it.label, it.itemCount) }
                }
            }
            val nextcloudDef = async {
                slowValue(ServiceType.NEXTCLOUD) { instance ->
                    val summary = nextcloud.getSummary(instance.id)
                    NextcloudFacts(freeSpaceGb = summary.freeSpaceGb, numFiles = summary.numFiles)
                }
            }

            val plexLibraries = plexDef.await()
            val nextcloudFacts = nextcloudDef.await()
            val refreshedAnything = plexLibraries != null || nextcloudFacts != null

            SlowFacts(
                plexLibraries = plexLibraries ?: previous.plexLibraries,
                nextcloud = nextcloudFacts ?: previous.nextcloud,
                generatedAtMillis = if (refreshedAnything) nowMillis else previous.generatedAtMillis
            )
        }

    /**
     * Resolves [type] and fetches one slow figure, or null if anything went wrong.
     *
     * Null means "keep what we had" to the caller, which is why every failure — unconfigured,
     * unreachable, timed out — collapses to the same answer. The timeout is far longer than the
     * fast tier's: this runs once a day in the background, and the Plex section walk over a slow
     * link legitimately takes longer than a tile refresh is allowed to.
     */
    private suspend fun <T> slowValue(
        type: ServiceType,
        fetch: suspend (instance: ServiceInstance) -> T
    ): T? {
        return try {
            val instance = serviceInstances.getPreferredInstance(type) ?: return null
            withTimeout(SLOW_TIER_TIMEOUT_MS) { fetch(instance) }
        } catch (error: TimeoutCancellationException) {
            Logger.w(TAG, "${type.displayName} slow refresh timed out after ${SLOW_TIER_TIMEOUT_MS}ms")
            null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Logger.w(TAG, "${type.displayName} slow refresh failed: ${error.message}")
            null
        }
    }

    /**
     * A tile whose numbers come from the slow-tier cache rather than the network.
     *
     * No timeout and no failure isolation, because there is no request to time out. Instance
     * resolution still goes through the same path, so an unconfigured service renders identically
     * whichever tier it belongs to.
     */
    private suspend fun cachedTile(
        key: DashboardTileKey,
        type: ServiceType,
        build: (instance: ServiceInstance) -> TileStatus
    ): DashboardTile {
        val instance = try {
            serviceInstances.getPreferredInstance(type)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Logger.w(TAG, "Could not resolve ${type.displayName} instance: ${error.message}")
            null
        }

        if (instance == null) return DashboardTile(key, type.displayName, TileStatus.NotConfigured)
        return DashboardTile(key, instance.label.ifBlank { type.displayName }, build(instance))
    }

    /**
     * Resolves the preferred instance for [type], runs [fetch] against it under a timeout, and
     * converts any failure into a degraded tile rather than letting it escape.
     */
    private suspend fun tile(
        key: DashboardTileKey,
        type: ServiceType,
        fetch: suspend (instance: ServiceInstance) -> List<TileMetric>
    ): DashboardTile = loadedTile(key, type) { TileStatus.Ready(fetch(it)) }

    /**
     * As [tile], but for tiles whose result is not a list of metrics.
     *
     * All the resolution, timeout and failure-isolation behaviour lives here; [tile] is the common
     * case expressed in terms of it.
     */
    private suspend fun loadedTile(
        key: DashboardTileKey,
        type: ServiceType,
        fetch: suspend (instance: ServiceInstance) -> TileStatus.Loaded
    ): DashboardTile {
        val instance = try {
            serviceInstances.getPreferredInstance(type)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Logger.w(TAG, "Could not resolve ${type.displayName} instance: ${error.message}")
            null
        }

        if (instance == null) {
            return DashboardTile(key, type.displayName, TileStatus.NotConfigured)
        }

        val title = instance.label.ifBlank { type.displayName }

        return try {
            DashboardTile(key, title, withTimeout(PER_TILE_TIMEOUT_MS) { fetch(instance) })
        } catch (error: TimeoutCancellationException) {
            // Caught BEFORE CancellationException on purpose — withTimeout signals by throwing a
            // subclass of it, so the usual "rethrow cancellation" rule would swallow our own timeout
            // and take the whole refresh down with it.
            Logger.w(TAG, "${type.displayName} timed out after ${PER_TILE_TIMEOUT_MS}ms")
            DashboardTile(key, title, TileStatus.Unavailable("Timed out"))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Logger.w(TAG, "${type.displayName} unavailable: ${error.message}")
            DashboardTile(key, title, TileStatus.Unavailable(error.message))
        }
    }

    private companion object {
        const val TAG = "DashboardAggregator"

        /**
         * Below OkHttp's own 15s connect/read timeouts, so a black-holed host degrades one tile
         * quickly instead of stalling the refresh.
         */
        const val PER_TILE_TIMEOUT_MS = 8_000L

        /**
         * Far longer than [PER_TILE_TIMEOUT_MS]: the slow tier runs once a day in the background
         * with nobody waiting on it, and Plex's per-section walk over a slow link legitimately
         * takes longer than a tile refresh may.
         */
        const val SLOW_TIER_TIMEOUT_MS = 45_000L

        /** Yesterday plus today plus five ahead — seven columns. */
        const val CALENDAR_DAYS_BEFORE = 1
        const val CALENDAR_DAYS_AFTER = 5
    }
}
