package com.homelab.app.data.repository

import com.homelab.app.data.remote.api.PlexApi
import com.homelab.app.data.remote.TlsClientSelector
import com.homelab.app.data.remote.dto.plex.PlexDashboardData
import com.homelab.app.data.remote.dto.plex.PlexHistoryItem
import com.homelab.app.data.remote.dto.plex.PlexLibrary
import com.homelab.app.data.remote.dto.plex.PlexRecentItem
import com.homelab.app.data.remote.dto.plex.PlexServerInfo
import com.homelab.app.data.remote.dto.plex.PlexSession
import com.homelab.app.data.remote.dto.plex.PlexStats
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Request

/**
 * The cheap slice of Plex that the home-screen widget needs, mirroring the `getSummary()`
 * convention already used by KomodoRepository and UptimeKumaRepository.
 */
data class PlexSummary(
    /** Every current session, including paused ones. */
    val activeStreams: Int,
    /** Sessions actually playing right now — usually the more interesting number. */
    val playingStreams: Int,
    /** Sessions the server is transcoding, i.e. the ones costing it CPU. */
    val transcodingStreams: Int,
    /**
     * How much is in the libraries, folded to one entry per media type.
     *
     * Empty when the section walk failed or returned nothing — the caller is expected to render the
     * stream counts regardless, so a Plex that answers `status/sessions` but not `library/sections`
     * still produces a useful tile.
     */
    val libraries: List<PlexLibraryTally> = emptyList()
)

/**
 * One media type's total across every library of that type, already labelled for display.
 *
 * Folded by type rather than listed per section because two show libraries ("TV" and "Anime") are
 * one number to someone glancing at a widget, and a row per section would not fit.
 */
data class PlexLibraryTally(val label: String, val itemCount: Int)

@Singleton
class PlexRepository @Inject constructor(
    private val api: PlexApi,
    private val tlsClientSelector: TlsClientSelector
) {

    suspend fun authenticate(url: String, apiKey: String, allowSelfSigned: Boolean = false) {
        withContext(Dispatchers.IO) {
            val clean = cleanUrl(url)
            val key = apiKey.trim()
            val request = Request.Builder()
                .url("$clean/identity")
                .addHeader("X-Plex-Token", key)
                .addHeader("Accept", "application/json")
                .build()

            tlsClientSelector.forAllowSelfSigned(allowSelfSigned).newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Plex authentication failed")
                }
            }
        }
    }

    suspend fun getDashboard(instanceId: String): PlexDashboardData = coroutineScope {
        val serverInfoDef = async { getServerInfo(instanceId) }
        val librariesDef = async { getLibrariesWithSizes(instanceId) }
        val activeSessionsDef = async { getActiveSessions(instanceId) }
        val recentlyAddedDef = async { getRecentlyAdded(instanceId) }
        val watchHistoryDef = async { getWatchHistory(instanceId) }

        val libs = librariesDef.await()
        var totalItems = 0
        var totalMovies = 0
        var totalShows = 0
        var totalEpisodes = 0
        var totalMusic = 0
        var totalPhotos = 0

        libs.forEach { lib ->
            totalItems += lib.itemCount
            when (lib.type) {
                "movie" -> totalMovies += lib.itemCount
                "show" -> {
                    totalShows += lib.itemCount
                    totalEpisodes += lib.episodeCount
                }
                "artist" -> totalMusic += lib.itemCount
                "photo" -> totalPhotos += lib.itemCount
            }
        }

        val stats = PlexStats(
            totalItems = totalItems,
            totalMovies = totalMovies,
            totalShows = totalShows,
            totalEpisodes = totalEpisodes,
            totalMusic = totalMusic,
            totalPhotos = totalPhotos
        )

        PlexDashboardData(
            serverInfo = serverInfoDef.await(),
            libraries = libs,
            stats = stats,
            activeSessions = activeSessionsDef.await(),
            recentlyAdded = recentlyAddedDef.await(),
            watchHistory = watchHistoryDef.await()
        )
    }

    private suspend fun getServerInfo(instanceId: String): PlexServerInfo {
        val payload = api.getServerInfo(instanceId = instanceId)
        val mc = payload["MediaContainer"]?.asObject() ?: return PlexServerInfo("Unknown", "Unknown", "Unknown")
        return PlexServerInfo(
            name = mc["friendlyName"]?.asString() ?: "Plex Server",
            platform = mc["platform"]?.asString() ?: "Unknown",
            version = mc["version"]?.asString() ?: "Unknown"
        )
    }

    private suspend fun getLibrariesWithSizes(instanceId: String): List<PlexLibrary> {
        val payload = api.getLibraries(instanceId = instanceId)
        val mc = payload["MediaContainer"]?.asObject() ?: return emptyList()
        val dirs = mc["Directory"]?.asArray() ?: return emptyList()

        val libs = dirs.mapNotNull { d ->
            val obj = d.asObject() ?: return@mapNotNull null
            val type = obj["type"]?.asString() ?: return@mapNotNull null
            PlexLibrary(
                id = obj["uuid"]?.asString() ?: "",
                key = obj["key"]?.asString() ?: "",
                title = obj["title"]?.asString() ?: "Unknown",
                type = type,
                scanner = obj["scanner"]?.asString() ?: "",
                agent = obj["agent"]?.asString() ?: "",
                createdAt = obj["createdAt"]?.asLong() ?: 0L,
                updatedAt = obj["updatedAt"]?.asLong(),
                sfSymbol = symbolForLib(type)
            )
        }.sortedBy { it.title.lowercase() }

        return coroutineScope {
            val defs = libs.map { lib ->
                async {
                    var finalCount = 0
                    var finalEpisodes = 0
                    var finalSize = 0L

                    try {
                        val sizePayload = api.getLibrarySize(key = lib.key, instanceId = instanceId)
                        val smc = sizePayload["MediaContainer"]?.asObject()

                        if (smc != null) {
                            finalCount = smc["totalSize"]?.asInt() ?: smc["size"]?.asInt() ?: 0
                            if (lib.type == "show") {
                                val epPayload = api.getLibrarySize(key = lib.key, type = 4, instanceId = instanceId)
                                val epMc = epPayload["MediaContainer"]?.asObject()
                                if (epMc != null) {
                                    finalEpisodes = epMc["totalSize"]?.asInt() ?: epMc["size"]?.asInt() ?: 0
                                }
                            }
                        }
                    } catch (e: Exception) {
                        // ignore size error
                    }

                    lib.copy(
                        itemCount = finalCount,
                        episodeCount = finalEpisodes,
                        totalSize = finalSize
                    )
                }
            }
            defs.map { it.await() }
        }
    }

    /**
     * The widget's slice: current streams, plus what is in the libraries.
     *
     * [getDashboard] also carries this information, but it fans out to five endpoints — including
     * recently-added and watch history, and a per-show episode count on top of the section walk.
     * That is far too heavy for a refresh cycle. This is sessions plus [getLibraryTallies], run
     * together, and the tallies degrade to empty rather than failing the call.
     */
    suspend fun getSummary(instanceId: String): PlexSummary = coroutineScope {
        // Started first so the section walk overlaps the sessions request rather than following it.
        val librariesDef = async {
            runCatching { getLibraryTallies(instanceId) }.getOrDefault(emptyList())
        }
        val sessions = getActiveSessions(instanceId)

        PlexSummary(
            activeStreams = sessions.size,
            playingStreams = sessions.count { it.playerState.equals("playing", ignoreCase = true) },
            transcodingStreams = sessions.count { it.isTranscoding },
            libraries = librariesDef.await()
        )
    }

    /**
     * Item counts per media type, cheaply enough to run on the widget's refresh cycle.
     *
     * Three things keep this affordable where [getLibrariesWithSizes] is not:
     *  - `X-Plex-Container-Size=0`, so each section replies with its `totalSize` and **no items**;
     *  - no second `type=4` request per show library, which is what makes that one O(2N);
     *  - sections run in parallel, so the cost is one round trip deep, not N.
     *
     * The counts are **series, not episodes**, for a show library: `/library/sections/{key}/all` on
     * a show section lists shows. Episodes would need the extra request per library for a number
     * that reads worse at a glance ("12,904") than the one it replaces.
     */
    private suspend fun getLibraryTallies(instanceId: String): List<PlexLibraryTally> {
        val payload = api.getLibraries(instanceId = instanceId)
        val mc = payload["MediaContainer"]?.asObject() ?: return emptyList()
        val dirs = mc["Directory"]?.asArray() ?: return emptyList()

        val sections = dirs.mapNotNull { d ->
            val obj = d.asObject() ?: return@mapNotNull null
            val type = obj["type"]?.asString() ?: return@mapNotNull null
            val key = obj["key"]?.asString() ?: return@mapNotNull null
            // Unknown section types are dropped rather than labelled by their raw Plex type — the
            // widget has no room for a row it cannot name.
            if (type !in LIBRARY_LABELS) null else type to key
        }

        val counted = coroutineScope {
            sections.map { (type, key) ->
                async {
                    // A section that errors contributes zero instead of taking the tile with it:
                    // one unreadable library should not cost you the count of the other four.
                    val count = runCatching {
                        val smc = api.getLibrarySize(key = key, instanceId = instanceId)["MediaContainer"]?.asObject()
                        smc?.get("totalSize")?.asInt() ?: smc?.get("size")?.asInt() ?: 0
                    }.getOrDefault(0)
                    type to count
                }
            }.map { it.await() }
        }

        // LIBRARY_LABELS order, not Plex's: the widget should not reshuffle its rows because a
        // library was renamed. Empty types are dropped — "Photos 0" is a row about nothing.
        return LIBRARY_LABELS.mapNotNull { (type, label) ->
            val total = counted.filter { it.first == type }.sumOf { it.second }
            if (total > 0) PlexLibraryTally(label, total) else null
        }
    }

    /** Public so callers can get session detail without paying for the full [getDashboard] fan-out. */
    suspend fun getActiveSessions(instanceId: String): List<PlexSession> {
        val payload = api.getActiveSessions(instanceId = instanceId)
        val mc = payload["MediaContainer"]?.asObject() ?: return emptyList()
        val metas = (mc["Metadata"] ?: mc["Video"] ?: mc["Track"])?.asArray() ?: return emptyList()

        return metas.mapNotNull { m ->
            val obj = m.asObject() ?: return@mapNotNull null
            val type = obj["type"]?.asString() ?: "unknown"
            
            val user = obj["User"]?.asObject()
            val player = obj["Player"]?.asObject()
            val sessionParams = obj["Session"]?.asObject()
            val mediaArr = obj["Media"]?.asArray()
            val mediaObj = mediaArr?.firstOrNull()?.asObject()
            val partArr = mediaObj?.get("Part")?.asArray()
            val partObj = partArr?.firstOrNull()?.asObject()
            val streamArr = partObj?.get("Stream")?.asArray()
            
            val isTranscoding = sessionParams?.get("location")?.asString() == "lan" &&
                (mediaObj?.get("videoProfile")?.asString() != null)
                // Actually in Plex it's TranscodeSession that indicates this reliably:
            val transcodeSession = obj["TranscodeSession"]?.asObject()
            val actualTranscoding = transcodeSession != null && transcodeSession["videoDecision"]?.asString() == "transcode"

            var bandwidth = 0L
            if (sessionParams != null) {
                bandwidth = sessionParams["bandwidth"]?.asLong() ?: 0L
            }

            PlexSession(
                id = sessionParams?.get("id")?.asString() ?: obj["sessionKey"]?.asString() ?: "",
                title = obj["title"]?.asString() ?: "Unknown",
                parentTitle = obj["parentTitle"]?.asString() ?: "",
                grandparentTitle = obj["grandparentTitle"]?.asString() ?: "",
                type = type,
                username = user?.get("title")?.asString() ?: "Unknown",
                playerPlatform = player?.get("title")?.asString() ?: player?.get("platform")?.asString() ?: "Unknown",
                playerState = player?.get("state")?.asString() ?: "stopped",
                isLocal = player?.get("local")?.asBoolean() ?: true,
                resolution = mediaObj?.get("videoResolution")?.asString() ?: "",
                isTranscoding = actualTranscoding,
                progressRatio = 0.0, // To do math if needed using viewOffset / duration
                bandwidth = bandwidth,
                posterUrl = obj["thumb"]?.asString() ?: "",
                duration = obj["duration"]?.asLong() ?: 0L,
                viewOffset = obj["viewOffset"]?.asLong() ?: 0L
            ).let { s ->
                val ratio = if (s.duration > 0) s.viewOffset.toDouble() / s.duration.toDouble() else 0.0
                s.copy(progressRatio = ratio.coerceIn(0.0, 1.0))
            }
        }
    }

    private suspend fun getRecentlyAdded(instanceId: String): List<PlexRecentItem> {
        val payload = api.getRecentlyAdded(instanceId = instanceId)
        val mc = payload["MediaContainer"]?.asObject() ?: return emptyList()
        val metas = (mc["Metadata"] ?: mc["Video"] ?: mc["Directory"])?.asArray() ?: return emptyList()

        return metas.mapNotNull { m ->
            val obj = m.asObject() ?: return@mapNotNull null
            val type = obj["type"]?.asString() ?: "unknown"
            PlexRecentItem(
                id = obj["ratingKey"]?.asString() ?: "",
                title = obj["title"]?.asString() ?: "Unknown",
                parentTitle = obj["parentTitle"]?.asString() ?: "",
                grandparentTitle = obj["grandparentTitle"]?.asString() ?: "",
                type = type,
                year = obj["year"]?.asInt(),
                addedAt = obj["addedAt"]?.asLong()?.times(1000) ?: 0L, // ms
                sfSymbol = symbolForLib(type)
            )
        }
    }

    private suspend fun getWatchHistory(instanceId: String): List<PlexHistoryItem> {
        val payload = api.getWatchHistory(instanceId = instanceId)
        val mc = payload["MediaContainer"]?.asObject() ?: return emptyList()
        val metas = (mc["Metadata"] ?: mc["Video"] ?: mc["Track"])?.asArray() ?: return emptyList()

        return metas.mapNotNull { m ->
            val obj = m.asObject() ?: return@mapNotNull null
            val type = obj["type"]?.asString() ?: "unknown"
            PlexHistoryItem(
                id = obj["ratingKey"]?.asString() ?: "",
                title = obj["title"]?.asString() ?: "Unknown",
                parentTitle = obj["parentTitle"]?.asString() ?: "",
                grandparentTitle = obj["grandparentTitle"]?.asString() ?: "",
                type = type,
                viewedAt = obj["viewedAt"]?.asLong()?.times(1000) ?: 0L,
                username = obj["accountID"]?.asString() ?: "User", // Actually it's AccountID in history
                playerPlatform = obj["clientPlatform"]?.asString() ?: "Unknown Player"
            )
        }
    }

    private fun cleanUrl(raw: String): String {
        var clean = raw.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) {
            clean = "https://$clean"
        }
        return clean.replace(Regex("/+$"), "") // remove trailing slash
    }

    private fun symbolForLib(type: String): String {
        return when (type) {
            "movie" -> "film.fill"
            "show", "episode" -> "tv.fill"
            "artist", "album", "track" -> "music.note"
            "photo" -> "photo.on.rectangle"
            else -> "folder.fill"
        }
    }

    private companion object {
        /**
         * Plex section types worth a row, in the order they should appear, with the label to print.
         *
         * "Series" rather than "Shows" because the count is of series and the widget sits next to a
         * Sonarr calendar that calls them the same thing. Ordered map: iteration order is the
         * render order.
         */
        val LIBRARY_LABELS = linkedMapOf(
            "movie" to "Movies",
            "show" to "Series",
            "artist" to "Artists",
            "photo" to "Photos"
        )
    }
}

// JSON helpers
private fun JsonElement?.asObject(): JsonObject? = this as? JsonObject
private fun JsonElement?.asArray(): JsonArray = this as? JsonArray ?: JsonArray(emptyList())
private fun JsonElement?.asPrimitive(): JsonPrimitive? = this as? JsonPrimitive
private fun JsonElement?.asString(): String? {
    val primitive = asPrimitive() ?: return null
    val content = primitive.content
    return if (content.equals("null", ignoreCase = true)) null else content
}
private fun JsonElement?.asInt(): Int {
    val primitive = asPrimitive() ?: return 0
    val content = primitive.content
    return content.toIntOrNull() ?: content.toDoubleOrNull()?.toInt() ?: 0
}
private fun JsonElement?.asLong(): Long {
    val primitive = asPrimitive() ?: return 0L
    val content = primitive.content
    return content.toLongOrNull() ?: content.toDoubleOrNull()?.toLong() ?: 0L
}
private fun JsonElement?.asDouble(): Double {
    val primitive = asPrimitive() ?: return 0.0
    val content = primitive.content
    return content.toDoubleOrNull() ?: 0.0
}
private fun JsonElement?.asBoolean(): Boolean {
    val primitive = asPrimitive() ?: return false
    val content = primitive.content
    return content.toBooleanStrictOrNull() ?: (content == "1")
}
