package com.homelab.app.widget

import com.homelab.app.domain.model.ScheduleDay
import com.homelab.app.domain.model.ScheduleEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The widget can't scroll, so whatever the planner returns has to fit, and nothing may vanish uncounted. */
class SchedulePlannerTest {

    private val today = "2030-01-02"

    private fun week(vararg counts: Int) = counts.mapIndexed { index, count ->
        ScheduleDay("2030-01-0${index + 1}", List(count) { ScheduleEntry("Show $it", 0, 1, 0) })
    }

    private fun heightOf(column: List<PlannedDay>, textSp: Int, fontScale: Float) =
        column.sumOf { it.lines * SchedulePlanner.lineHeightDp(textSp, fontScale).toDouble() + 2 * SchedulePlanner.DAY_PADDING_DP }

    @Test
    fun `every plan fits and accounts for every show`() {
        val weeks = listOf(
            week(0, 0, 0, 0, 0, 0, 0),
            week(1, 4, 3, 3, 4, 2, 1),
            week(0, 15, 2, 0, 11, 1, 1),
            week(9, 9, 9, 9, 9, 9, 9)
        )
        for (days in weeks) for (height in 180..900 step 15) for (columns in 1..2) for (scale in listOf(0.85f, 1f, 1.3f)) {
            val plan = SchedulePlanner.plan(days, today, height.toFloat(), columns, scale)
            val case = "height=$height columns=$columns scale=$scale"
            assertTrue(case, plan.columns.size <= columns)
            plan.columns.forEach { assertTrue(case, heightOf(it, plan.textSp, scale) <= height + 0.01) }
            plan.columns.flatten().forEach { assertEquals(case, it.day.entries.size, it.entries.size + it.hidden) }
            if (plan.columns.flatten().size == days.size) assertEquals(case, days, plan.columns.flatten().map { it.day })
        }
    }

    @Test
    fun `a quiet week uses the largest text in one column`() {
        val plan = SchedulePlanner.plan(week(1, 1, 1, 1, 1, 1, 1), today, 500f, 2, 1f)
        assertEquals(SchedulePlanner.MAX_TEXT_SP, plan.textSp)
        assertEquals(1, plan.columns.size)
    }

    @Test
    fun `a busy week prefers a second column over smaller text`() {
        val plan = SchedulePlanner.plan(week(1, 4, 3, 3, 4, 2, 1), today, 320f, 2, 1f)
        assertEquals(SchedulePlanner.MAX_TEXT_SP, plan.textSp)
        assertEquals(2, plan.columns.size)
    }

    @Test
    fun `other days are shortened before today`() {
        val plan = SchedulePlanner.plan(week(6, 6, 6, 6, 6, 6, 6), today, 400f, 1, 1f)
        val (todays, others) = plan.columns.flatten().partition { it.day.date == today }
        assertEquals(0, todays.single().hidden)
        assertTrue(others.all { it.hidden > 0 })
    }

    @Test
    fun `spare lines are used instead of collapsing other days`() {
        val height = 450f
        val plan = SchedulePlanner.plan(week(2, 13, 6, 8, 12, 5, 7), today, height, 1, 1f)
        val unused = height - heightOf(plan.columns.single(), plan.textSp, 1f)
        assertTrue("$unused dp left over", unused < SchedulePlanner.lineHeightDp(plan.textSp, 1f))
    }

    @Test
    fun `a tiny widget drops yesterday before today and shows some of today`() {
        val plan = SchedulePlanner.plan(week(1, 4, 3, 3, 4, 2, 1), today, 95f, 1, 1f)
        val days = plan.columns.single()
        assertEquals(today, days.first().day.date)
        assertTrue(days.first().entries.isNotEmpty())
    }
}
