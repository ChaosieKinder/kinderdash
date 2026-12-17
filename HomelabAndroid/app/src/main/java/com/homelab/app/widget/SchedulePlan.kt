package com.homelab.app.widget

import com.homelab.app.domain.model.ScheduleDay
import kotlin.math.ceil

/** @property scrolls The week is taller than the space even at the smallest text size. */
internal data class SchedulePlan(
    val textSp: Int,
    val columns: List<List<ScheduleDay>>,
    val scrolls: Boolean
)

/**
 * Chooses a text size and column count for the week. Every show is always listed.
 *
 * Order of preference: largest text, one column over two at the same size, and only when the smallest
 * text in the most columns still doesn't fit, scrolling. Glance clips overflow silently, so the height
 * has to be worked out here rather than noticed later.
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

    /** An empty day still takes a line, for its dash. */
    fun heightDp(days: List<ScheduleDay>, textSp: Int, fontScale: Float): Float =
        days.sumOf { it.entries.size.coerceAtLeast(1) } * lineHeightDp(textSp, fontScale) +
            days.size * 2 * DAY_PADDING_DP

    fun plan(
        days: List<ScheduleDay>,
        availableHeightDp: Float,
        maxColumns: Int,
        fontScale: Float
    ): SchedulePlan {
        for (textSp in MAX_TEXT_SP downTo MIN_TEXT_SP) {
            for (count in 1..maxColumns) {
                val columns = split(days, count)
                if (columns.all { heightDp(it, textSp, fontScale) <= availableHeightDp }) {
                    return SchedulePlan(textSp, columns, scrolls = false)
                }
            }
        }
        return SchedulePlan(MIN_TEXT_SP, split(days, maxColumns), scrolls = true)
    }

    /** Days stay in order, so there is only one thing to choose: where the second column starts. */
    private fun split(days: List<ScheduleDay>, columns: Int): List<List<ScheduleDay>> {
        if (columns == 1 || days.size < 2) return listOf(days)
        val at = (1 until days.size).minBy {
            maxOf(heightDp(days.take(it), MIN_TEXT_SP, 1f), heightDp(days.drop(it), MIN_TEXT_SP, 1f))
        }
        return listOf(days.take(at), days.drop(at))
    }
}
