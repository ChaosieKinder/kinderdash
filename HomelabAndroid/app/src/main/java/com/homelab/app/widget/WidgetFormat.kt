package com.homelab.app.widget

import com.homelab.app.domain.model.ServicesSection
import com.homelab.app.domain.model.StorageVolume
import com.homelab.app.domain.model.WidgetData
import java.util.Locale

internal enum class Severity { GOOD, WARNING, DANGER }

/** 1024-based but labelled GB/TB, the way Windows reports the same disks. */
internal fun formatBytes(bytes: Long): String {
    val gb = bytes / (1024.0 * 1024 * 1024)
    return if (gb < 1000) String.format(Locale.getDefault(), "%.0f GB", gb)
    else String.format(Locale.getDefault(), "%.1f TB", gb / 1024)
}

/** Used and free labels for a column [widthDp] wide. The bar already shows used, so that goes first. */
internal fun storageLabels(volume: StorageVolume, widthDp: Float, textSp: Int, fontScale: Float): Pair<String, String> {
    val used = formatBytes(volume.usedBytes)
    val free = formatBytes(volume.totalBytes - volume.usedBytes) + " free"
    val roomFor = (widthDp / (textSp * fontScale * AVERAGE_CHAR_WIDTH)).toInt()
    return listOf("$used used", used).firstOrNull { it.length + free.length + 1 <= roomFor }.orEmpty() to free
}

/** Width of a typical character as a share of the text size, with a little margin over Roboto's 0.48. */
private const val AVERAGE_CHAR_WIDTH = 0.52f

internal fun usedFraction(volume: StorageVolume): Float =
    if (volume.totalBytes <= 0) 0f
    else (volume.usedBytes.toFloat() / volume.totalBytes).coerceIn(0f, 1f)

internal fun storageSeverity(volume: StorageVolume): Severity = when {
    usedFraction(volume) >= 0.90f -> Severity.DANGER
    usedFraction(volume) >= 0.75f -> Severity.WARNING
    else -> Severity.GOOD
}

/** Two or more down at once usually means a host or the network, so that is the red case. */
internal fun servicesSeverity(services: ServicesSection): Severity = when {
    services.hostsDown.isNotEmpty() || services.problems.size > 1 -> Severity.DANGER
    services.problems.isNotEmpty() -> Severity.WARNING
    else -> Severity.GOOD
}

internal fun servicesDetail(services: ServicesSection): String? = when {
    services.hostsDown.isNotEmpty() -> services.hostsDown.joinToString() + " offline"
    services.problems.isNotEmpty() -> services.problems.joinToString()
    else -> null
}

/** Sections the service can no longer refresh, or null when everything is current. */
internal fun staleNotice(data: WidgetData): String? {
    val stale = buildList {
        if (data.schedule?.stale == true) add("Schedule")
        if (data.storage?.stale == true) add("Storage")
        if (data.services?.stale == true) add("Services")
    }
    return if (stale.isEmpty()) null else stale.joinToString() + " out of date"
}
