package com.homelab.app.widget

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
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
import com.homelab.app.domain.model.ScheduleDay
import com.homelab.app.domain.model.ScheduleEntry
import com.homelab.app.domain.model.ScheduleSection
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/**
 * The week's downloads, filling most of a home-screen page. [StatusWidget] goes with it.
 *
 * The schedule scrolls only when [SchedulePlanner] can't make the week fit.
 *
 * Renders only what [WidgetStore] holds. Fetching is [DashboardRefreshWorker]'s job.
 */
class KinderDashWidget : GlanceAppWidget() {

    /**
     * Exact, not Responsive: fitting the schedule needs the real height, and Responsive only
     * reports the nearest declared size. On Android 12+ the launcher lists every size it may use, so
     * a foldable's two screens are both rendered up front.
     */
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = widgetSnapshot(context)
        provideContent { SchedulePage(snapshot, System.currentTimeMillis()) }
    }
}

private val Gap = 8.dp
private val HeaderHeight = 32.dp

/** From this width the schedule may use two columns. */
private val WideFrom = 440.dp

/** Glance drops everything past the tenth child of a Row or Column. */
private const val MAX_CHILDREN = 10

@Composable
internal fun SchedulePage(snapshot: WidgetSnapshot, nowMillis: Long) {
    val size = LocalSize.current
    val fontScale = LocalContext.current.resources.configuration.fontScale
    val data = snapshot.data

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
                    height = size.height - PagePadding * 2 - HeaderHeight - Gap - CardPadding * 2,
                    maxColumns = if (size.width >= WideFrom) 2 else 1,
                    fontScale = fontScale
                )
            }
        }
    }
}

@Composable
private fun Header(snapshot: WidgetSnapshot, nowMillis: Long) {
    val context = LocalContext.current
    val data = snapshot.data
    val warning = data?.let { snapshot.error ?: scheduleNotice(it) }
    // A clock time rather than "5m ago": the widget is only redrawn every 15 minutes, so an age
    // would freeze at whatever it said last.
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
    val plan = SchedulePlanner.plan(schedule.days, height.value, maxColumns, fontScale)

    if (plan.scrolls) {
        // One item, so both columns scroll together. A list takes the taps on it, so the refresh that
        // the rest of the page gets from its root has to be repeated here.
        LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
            item {
                Week(
                    plan, today, fontScale,
                    GlanceModifier.fillMaxWidth().clickable(actionRunCallback<RefreshWidgetAction>())
                )
            }
        }
    } else {
        Week(plan, today, fontScale, GlanceModifier.fillMaxWidth())
    }
}

@Composable
private fun Week(plan: SchedulePlan, today: String, fontScale: Float, modifier: GlanceModifier) {
    Row(modifier = modifier) {
        plan.columns.forEachIndexed { index, days ->
            if (index > 0) Spacer(GlanceModifier.width(20.dp))
            Column(modifier = GlanceModifier.defaultWeight()) {
                days.forEach { DayBlock(it, isToday = it.date == today, plan.textSp, fontScale) }
            }
        }
    }
}

@Composable
private fun DayBlock(day: ScheduleDay, isToday: Boolean, textSp: Int, fontScale: Float) {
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
                text = dayName(LocalDate.parse(day.date)),
                maxLines = 1,
                style = TextStyle(
                    color = ColorProvider(if (isToday) Green else Muted),
                    fontSize = textSp.sp(),
                    fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal
                )
            )
        }
        Column(modifier = GlanceModifier.defaultWeight()) {
            if (day.entries.isEmpty()) {
                Line(lineHeight) { LineText("–", Muted, textSp) }
            }
            day.entries.chunked(MAX_CHILDREN).forEach { chunk ->
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    chunk.forEach { EntryLine(it, textSp, lineHeight) }
                }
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
