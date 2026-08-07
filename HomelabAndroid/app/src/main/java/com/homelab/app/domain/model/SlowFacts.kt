package com.homelab.app.domain.model

import kotlinx.serialization.Serializable

/**
 * The half of the widget's data that does not change on a fifteen-minute timescale.
 *
 * ── Why this exists ──────────────────────────────────────────────────────────────────────────
 * Refresh cadence is a property of a *number*, not of a service or a tile. The Plex tile holds the
 * fastest-moving figure on the widget (who is streaming right now) and the slowest (how many films
 * are in the library) side by side, so no per-tile or per-widget refresh rate can be right for both.
 * Splitting on the number is the only split that actually fits the data.
 *
 * The cost this avoids is concentrated in Plex: counting libraries takes one request per section on
 * top of the sections list, and it was running every fifteen minutes — ~96 times a day to learn a
 * figure that moves maybe twice. Everything else on the widget is one request per refresh.
 *
 * ── Raw figures, not rendered metrics ────────────────────────────────────────────────────────
 * This deliberately stores *inputs* rather than finished [TileMetric]s. Nextcloud's storage bar is
 * the reason: its percentage is derived from the hand-entered capacity on the service instance, so
 * caching the computed metric would mean editing that capacity in settings had no visible effect
 * until the next daily run. Caching free space instead keeps the arithmetic on the fast path where
 * it can see the current setting.
 */
@Serializable
data class SlowFacts(
    val plexLibraries: List<LibraryTally> = emptyList(),
    val nextcloud: NextcloudFacts? = null,
    /** When these figures were last successfully refreshed; 0 means never. */
    val generatedAtMillis: Long = 0L
) {
    /** True before the first slow run has landed anything — the tiles that depend on it are blank. */
    val isEmpty: Boolean get() = plexLibraries.isEmpty() && nextcloud == null
}

/** One media type's total, already labelled. Mirrors the repository's tally in serialisable form. */
@Serializable
data class LibraryTally(val label: String, val itemCount: Int)

/**
 * Nextcloud's slow figures. Free space rather than a percentage — see the note on [SlowFacts] about
 * why the capacity arithmetic has to stay on the fast path.
 */
@Serializable
data class NextcloudFacts(val freeSpaceGb: Int, val numFiles: Long)
