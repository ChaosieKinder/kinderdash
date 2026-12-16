package com.homelab.app.widget

import com.homelab.app.domain.model.ScheduleDay
import com.homelab.app.domain.model.ScheduleEntry
import kotlin.math.ceil

/** One day as it will be drawn. [hidden] entries become a single "+N more" line. */
internal data class PlannedDay(
    val day: ScheduleDay,
    val entries: List<ScheduleEntry>,
    val hidden: Int
) {
    /** An empty day still takes a line, for its dash. */
    val lines: Int get() = (entries.size + if (hidden > 0) 1 else 0).coerceAtLeast(1)
}

internal data class SchedulePlan(val textSp: Int, val columns: List<List<PlannedDay>>)

/**
 * Chooses a text size, column count and, as a last resort, what to leave out, so the whole week fits.
 *
 * The widget doesn't scroll, and Glance clips overflow silently, so anything that doesn't fit has to
 * be dropped on purpose and counted. Order of preference: largest text, one column over two at the
 * same size, then fewer lines per day. Today is the last day to lose lines.
 */
internal object SchedulePlanner {
    const val MAX_TEXT_SP = 16
    const val MIN_TEXT_SP = 12
    const val DAY_PADDING_DP = 3f

    private const val LINE_PADDING_DP = 1f

    /** Roboto's line box is about 1.33 x the text size; the rest is margin for other fonts. */
    private const val LINE_HEIGHT_RATIO = 1.4f

    /** Whole dp, because fractions are rounded up per line when drawn and add up over a full page. */
    fun lineHeightDp(textSp: Int, fontScale: Float): Float =
        ceil(textSp * LINE_HEIGHT_RATIO * fontScale + 2 * LINE_PADDING_DP)

    fun plan(
        days: List<ScheduleDay>,
        todayDate: String,
        availableHeightDp: Float,
        maxColumns: Int,
        fontScale: Float
    ): SchedulePlan {
        val full = days.map { PlannedDay(it, it.entries, 0) }
        for (textSp in MAX_TEXT_SP downTo MIN_TEXT_SP) {
            for (columns in 1..maxColumns) {
                arrange(full, columns, textSp, availableHeightDp, fontScale)?.let { return it }
            }
        }

        // Below the size where every day gets a line, past days go first and then the furthest ones.
        var kept = days
        fun attempt(limits: IntArray) = arrange(
            kept.mapIndexed { index, day -> capTo(day, limits[index]) },
            maxColumns, MIN_TEXT_SP, availableHeightDp, fontScale
        )
        while (kept.isNotEmpty() && attempt(IntArray(kept.size) { 1 }) == null) {
            kept = if (kept.first().date < todayDate) kept.drop(1) else kept.dropLast(1)
        }
        if (kept.isEmpty()) return SchedulePlan(MIN_TEXT_SP, emptyList())

        // Everyone starts with one line; spare ones go to today first, then evenly to the others.
        val limits = IntArray(kept.size) { 1 }
        fun grow(index: Int): Boolean {
            if (limits[index] >= kept[index].entries.size) return false
            limits[index]++
            if (attempt(limits) != null) return true
            limits[index]--
            return false
        }
        val (today, others) = kept.indices.partition { kept[it].date == todayDate }
        today.forEach { while (grow(it)) Unit }
        while (others.count { grow(it) } > 0) Unit
        return attempt(limits)!!
    }

    private fun capTo(day: ScheduleDay, lines: Int): PlannedDay =
        if (day.entries.size <= lines) {
            PlannedDay(day, day.entries, 0)
        } else {
            val shown = day.entries.take(lines - 1)
            PlannedDay(day, shown, day.entries.size - shown.size)
        }

    private fun arrange(
        days: List<PlannedDay>,
        columns: Int,
        textSp: Int,
        availableHeightDp: Float,
        fontScale: Float
    ): SchedulePlan? {
        val line = lineHeightDp(textSp, fontScale)
        fun height(part: List<PlannedDay>) =
            part.sumOf { (it.lines * line + 2 * DAY_PADDING_DP).toDouble() }.toFloat()

        if (columns == 1 || days.size < 2) {
            return if (height(days) <= availableHeightDp) SchedulePlan(textSp, listOf(days)) else null
        }
        // Days stay in order, so there is only one thing to choose: where the second column starts.
        val split = (1 until days.size).minBy { maxOf(height(days.take(it)), height(days.drop(it))) }
        val parts = listOf(days.take(split), days.drop(split))
        return if (parts.all { height(it) <= availableHeightDp }) SchedulePlan(textSp, parts) else null
    }
}
