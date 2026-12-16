package com.homelab.app.widget

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.homelab.app.R
import com.homelab.app.data.local.WidgetSnapshot
import com.homelab.app.data.local.WidgetStore
import com.homelab.app.domain.model.EntryState
import com.homelab.app.domain.model.ScheduleEntry
import com.homelab.app.domain.model.ScheduleSection
import com.homelab.app.domain.model.ServicesSection
import com.homelab.app.domain.model.StorageVolume
import com.homelab.app.domain.model.WidgetData
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/**
 * The point of this fork: one full-page widget with the week's downloads, disk space and service
 * status. It never scrolls; [SchedulePlanner] makes the schedule fit whatever space is left.
 *
 * Renders only what [WidgetStore] holds. Fetching is [DashboardRefreshWorker]'s job.
 */
class KinderDashWidget : GlanceAppWidget() {

    /**
     * Exact, not Responsive: fitting without scrolling needs the real height, and Responsive only
     * reports the nearest declared size. On Android 12+ the launcher lists every size it may use, so
     * a foldable's two screens are both rendered up front.
     */
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val store = EntryPointAccessors
            .fromApplication(context.applicationContext, WidgetEntryPoint::class.java)
            .widgetStore()
        val snapshot = store.snapshot()
        provideContent { WidgetPage(snapshot, System.currentTimeMillis()) }
    }
}

// Opaque cards on a transparent page: the widget floats on the wallpaper, and the text keeps its
// contrast whatever is behind it.
private val Card = Color(0xFF1F2933)
private val Track = Color(0xFF374350)
private val Foreground = Color(0xFFF3F4F6)
private val Muted = Color(0xFF9CA3AF)
private val Green = Color(0xFF2FB38F)
private val Amber = Color(0xFFF5B942)
private val Red = Color(0xFFF87171)

private val PagePadding = 12.dp
private val CardPadding = 12.dp
private val Gap = 8.dp
private val HeaderHeight = 32.dp

/** From this width the schedule may use two columns and the footer fits on one row. */
private val WideFrom = 440.dp

/** Glance drops everything past the tenth child of a Row or Column. */
private const val MAX_CHILDREN = 10

@Composable
internal fun WidgetPage(snapshot: WidgetSnapshot, nowMillis: Long) {
    val size = LocalSize.current
    val fontScale = LocalContext.current.resources.configuration.fontScale
    val wide = size.width >= WideFrom
    val data = snapshot.data
    val footerHeight = footerHeight(wide, fontScale)

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .padding(PagePadding)
            .clickable(actionRunCallback<RefreshWidgetAction>())
    ) {
        Header(snapshot, nowMillis)
        Spacer(GlanceModifier.height(Gap))

        Column(
            modifier = GlanceModifier.fillMaxWidth().defaultWeight()
                .background(Card).cornerRadius(16.dp).padding(CardPadding)
        ) {
            when {
                data == null -> Message(emptyMessage(snapshot.error))
                data.schedule == null -> Message("Schedule unavailable")
                else -> Schedule(
                    schedule = data.schedule,
                    nowMillis = nowMillis,
                    height = size.height - PagePadding * 2 - HeaderHeight - Gap * 2 -
                        footerHeight - CardPadding * 2,
                    maxColumns = if (wide) 2 else 1,
                    fontScale = fontScale
                )
            }
        }

        if (data != null) {
            Spacer(GlanceModifier.height(Gap))
            Footer(data, wide, footerHeight)
        }
    }
}

private fun emptyMessage(error: String?): String = when (error) {
    null -> "Loading…"
    DashboardRefreshWorker.NOT_SET_UP -> "Open KinderDash and add the widget service address in Settings"
    else -> "$error. Tap to retry"
}

@Composable
private fun Message(text: String) =
    Text(text, style = TextStyle(color = ColorProvider(Muted), fontSize = 15.sp()))

@Composable
private fun Header(snapshot: WidgetSnapshot, nowMillis: Long) {
    val context = LocalContext.current
    val data = snapshot.data
    val warning = data?.let { snapshot.error ?: staleNotice(it) }
    // A clock time rather than "5m ago": the widget isn't redrawn while offline, so an age would
    // freeze at whatever it said last.
    val updated = data?.let { formatUpdated(context, it.generatedAt, nowMillis) }

    Row(
        modifier = GlanceModifier.fillMaxWidth().height(HeaderHeight),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            provider = ImageProvider(R.drawable.kinderdash_mark),
            contentDescription = null,
            modifier = GlanceModifier.size(28.dp)
        )
        Spacer(GlanceModifier.width(8.dp))
        Text(
            text = data?.title ?: "KinderDash",
            maxLines = 1,
            style = TextStyle(color = ColorProvider(Foreground), fontSize = 20.sp(), fontWeight = FontWeight.Bold),
            modifier = GlanceModifier.defaultWeight()
        )
        Text(
            text = listOfNotNull(warning, updated).joinToString(" · "),
            maxLines = 1,
            style = TextStyle(color = ColorProvider(if (warning != null) Amber else Muted), fontSize = 12.sp())
        )
    }
}

private fun formatUpdated(context: Context, updatedMillis: Long, nowMillis: Long): String {
    val time = DateFormat.getTimeFormat(context).format(Date(updatedMillis))
    val date = localDate(updatedMillis)
    return if (date == localDate(nowMillis)) time else "${dayName(date)} $time"
}

private fun localDate(millis: Long): LocalDate =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()

private fun dayName(date: LocalDate): String =
    date.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.getDefault())

@Composable
private fun Schedule(
    schedule: ScheduleSection,
    nowMillis: Long,
    height: Dp,
    maxColumns: Int,
    fontScale: Float
) {
    val today = localDate(nowMillis).toString()
    val plan = SchedulePlanner.plan(schedule.days, today, height.value, maxColumns, fontScale)

    Row(modifier = GlanceModifier.fillMaxSize()) {
        plan.columns.forEachIndexed { index, days ->
            if (index > 0) Spacer(GlanceModifier.width(20.dp))
            Column(modifier = GlanceModifier.defaultWeight().fillMaxHeight()) {
                days.forEach { DayBlock(it, isToday = it.day.date == today, plan.textSp, fontScale) }
            }
        }
    }
}

@Composable
private fun DayBlock(planned: PlannedDay, isToday: Boolean, textSp: Int, fontScale: Float) {
    val lineHeight = SchedulePlanner.lineHeightDp(textSp, fontScale).dp
    Row(
        modifier = GlanceModifier.fillMaxWidth()
            .padding(vertical = SchedulePlanner.DAY_PADDING_DP.dp)
    ) {
        Row(
            modifier = GlanceModifier.width((textSp * 2.9f * fontScale).dp).height(lineHeight),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = dayName(LocalDate.parse(planned.day.date)),
                maxLines = 1,
                style = TextStyle(
                    color = ColorProvider(if (isToday) Green else Muted),
                    fontSize = textSp.sp(),
                    fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal
                )
            )
        }
        Column(modifier = GlanceModifier.defaultWeight()) {
            if (planned.entries.isEmpty() && planned.hidden == 0) {
                Line(lineHeight) { LineText("–", Muted, textSp) }
            }
            planned.entries.chunked(MAX_CHILDREN).forEach { chunk ->
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    chunk.forEach { EntryLine(it, textSp, lineHeight) }
                }
            }
            if (planned.hidden > 0) {
                val label = if (planned.entries.isEmpty()) "${planned.hidden} shows" else "+${planned.hidden} more"
                Line(lineHeight) { LineText(label, Muted, textSp) }
            }
        }
    }
}

@Composable
private fun EntryLine(entry: ScheduleEntry, textSp: Int, lineHeight: Dp) {
    val context = LocalContext.current
    val count = if (entry.total > 1) "${entry.downloaded}/${entry.total} " else ""
    val (status, color) = when (entry.state) {
        EntryState.DOWNLOADED -> "✓" to Green
        EntryState.DOWNLOADING -> "↓" to Amber
        EntryState.AIRED -> "Aired" to Amber
        EntryState.UPCOMING -> DateFormat.getTimeFormat(context).format(Date(entry.airsAt)) to Muted
    }
    Line(lineHeight) {
        LineText(entry.title, Foreground, textSp, GlanceModifier.defaultWeight())
        Spacer(GlanceModifier.width(8.dp))
        LineText(count + status, color, textSp)
    }
}

/** A fixed-height row, so the drawn height is exactly what [SchedulePlanner] budgeted for. */
@Composable
private fun Line(height: Dp, content: @Composable RowScope.() -> Unit) = Row(
    modifier = GlanceModifier.fillMaxWidth().height(height),
    verticalAlignment = Alignment.CenterVertically,
    content = content
)

@Composable
private fun LineText(text: String, color: Color, textSp: Int, modifier: GlanceModifier = GlanceModifier) =
    Text(text, modifier, TextStyle(color = ColorProvider(color), fontSize = textSp.sp()), maxLines = 1)

private const val FOOTER_TITLE_SP = 13
private const val FOOTER_DETAIL_SP = 12
private val BarHeight = 6.dp
private val BarGap = 5.dp
private val ColumnGap = 16.dp

private fun textHeight(sp: Int, fontScale: Float): Dp = (sp * 1.4f * fontScale).dp

private fun footerHeight(wide: Boolean, fontScale: Float): Dp {
    val storage = textHeight(FOOTER_TITLE_SP, fontScale) + BarGap * 2 + BarHeight +
        textHeight(FOOTER_DETAIL_SP, fontScale) + CardPadding * 2
    return if (wide) storage else storage + Gap + textHeight(FOOTER_TITLE_SP, fontScale)
}

@Composable
private fun Footer(data: WidgetData, wide: Boolean, height: Dp) {
    Column(
        modifier = GlanceModifier.fillMaxWidth().height(height)
            .background(Card).cornerRadius(16.dp).padding(CardPadding)
    ) {
        Row(modifier = GlanceModifier.fillMaxWidth()) {
            val volumes = data.storage?.volumes.orEmpty()
            val columns = (volumes.size + if (wide) 1 else 0).coerceAtLeast(1)
            val columnWidth = (LocalSize.current.width - PagePadding * 2 - CardPadding * 2 - ColumnGap * (columns - 1)) / columns
            if (volumes.isEmpty()) {
                Column(modifier = GlanceModifier.defaultWeight()) { Message("Storage unavailable") }
            }
            volumes.forEachIndexed { index, volume ->
                if (index > 0) Spacer(GlanceModifier.width(ColumnGap))
                Volume(volume, columnWidth, GlanceModifier.defaultWeight())
            }
            if (wide) {
                Spacer(GlanceModifier.width(ColumnGap))
                Column(modifier = GlanceModifier.defaultWeight()) { Services(data.services, stacked = true) }
            }
        }
        if (!wide) {
            Spacer(GlanceModifier.height(Gap))
            Services(data.services, stacked = false)
        }
    }
}

@Composable
private fun Volume(volume: StorageVolume, width: Dp, modifier: GlanceModifier) {
    val fontScale = LocalContext.current.resources.configuration.fontScale
    val (used, free) = storageLabels(volume, width.value, FOOTER_DETAIL_SP, fontScale)
    Column(modifier = modifier) {
        FooterText(volume.name, Foreground, FOOTER_TITLE_SP)
        Spacer(GlanceModifier.height(BarGap))
        LinearProgressIndicator(
            progress = usedFraction(volume),
            color = ColorProvider(colorFor(storageSeverity(volume))),
            backgroundColor = ColorProvider(Track),
            modifier = GlanceModifier.fillMaxWidth().height(BarHeight)
        )
        Spacer(GlanceModifier.height(BarGap))
        Row(modifier = GlanceModifier.fillMaxWidth()) {
            FooterText(used, Muted, FOOTER_DETAIL_SP, GlanceModifier.defaultWeight())
            FooterText(free, Muted, FOOTER_DETAIL_SP)
        }
    }
}

@Composable
private fun Services(services: ServicesSection?, stacked: Boolean) {
    if (services == null) {
        FooterText("Services unavailable", Muted, FOOTER_TITLE_SP)
        return
    }
    val color = colorFor(servicesSeverity(services))
    val count = "● ${services.running}/${services.total} containers"
    val detail = servicesDetail(services)
    if (stacked) {
        FooterText(count, color, FOOTER_TITLE_SP)
        Spacer(GlanceModifier.height(BarGap))
        FooterText(detail ?: "All running", if (detail == null) Muted else color, FOOTER_DETAIL_SP)
    } else {
        FooterText(if (detail == null) count else "$count · $detail", color, FOOTER_TITLE_SP)
    }
}

@Composable
private fun FooterText(text: String, color: Color, sizeSp: Int, modifier: GlanceModifier = GlanceModifier) = Text(
    text = text,
    modifier = modifier,
    maxLines = 1,
    style = TextStyle(
        color = ColorProvider(color),
        fontSize = sizeSp.sp(),
        fontWeight = if (sizeSp == FOOTER_TITLE_SP) FontWeight.Medium else FontWeight.Normal
    )
)

private fun colorFor(severity: Severity): Color = when (severity) {
    Severity.GOOD -> Green
    Severity.WARNING -> Amber
    Severity.DANGER -> Red
}

private fun Int.sp() = TextUnit(toFloat(), TextUnitType.Sp)

/** GlanceAppWidget is constructed by the framework, so Hilt has to be reached rather than injected. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun widgetStore(): WidgetStore
}
