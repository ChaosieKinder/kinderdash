package com.homelab.app.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The widget service's response, and also what is cached on the phone between refreshes.
 *
 * Mirrors `WidgetService/src/Contracts.cs`. A null section means the service has never reached that
 * source; `stale` means it did once but can't any more, and the last good figures are being shown.
 */
@Serializable
data class WidgetData(
    val title: String,
    val generatedAt: Long,
    val schedule: ScheduleSection? = null,
    val storage: StorageSection? = null,
    val services: ServicesSection? = null
)

@Serializable
data class ScheduleSection(val stale: Boolean = false, val days: List<ScheduleDay>)

@Serializable
data class ScheduleDay(
    /** ISO local date. Kept as a date so "today" is right even when a cached copy is drawn. */
    val date: String,
    val entries: List<ScheduleEntry>
)

@Serializable
data class ScheduleEntry(
    val title: String,
    val airsAt: Long,
    val total: Int,
    val downloaded: Int,
    val state: EntryState = EntryState.UPCOMING
)

@Serializable
enum class EntryState {
    @SerialName("upcoming") UPCOMING,
    @SerialName("aired") AIRED,
    @SerialName("downloading") DOWNLOADING,
    @SerialName("downloaded") DOWNLOADED
}

@Serializable
data class StorageSection(val stale: Boolean = false, val volumes: List<StorageVolume>)

@Serializable
data class StorageVolume(val name: String, val usedBytes: Long, val totalBytes: Long)

@Serializable
data class ServicesSection(
    val stale: Boolean = false,
    val running: Int,
    val total: Int,
    val problems: List<String> = emptyList(),
    /** Their containers are absent from [running] and [total], so equal counts are not "all fine". */
    val hostsDown: List<String> = emptyList()
)
