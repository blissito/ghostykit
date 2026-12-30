package studio.ghosty.kit.calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.TimeZone

class CalendarTest {
    @Test fun daysMatchTheRealCalendar() {
        // Contra java.time, que en la JVM sí está: 60 años, con sus bisiestos
        var d = LocalDate.of(1995, 1, 1)
        repeat(22_000) {
            val day = Day(d.toEpochDay())
            assertEquals(d.toString(), day.toString()); assertEquals(d.dayOfWeek.value, day.weekday); assertEquals(day, Day.of(d.year, d.monthValue, d.dayOfMonth)); assertEquals(day, Day.parse(d.toString()))
            d = d.plusDays(1)
        }
    }

    @Test fun weeksStartOnMonday() {
        assertEquals("2026-12-28", Day.parse("2027-01-03")!!.weekStart().toString())
        assertEquals("2026-12-28", Day.parse("2026-12-28")!!.weekStart().toString())
        assertEquals("2027-01-03", Day.parse("2026-12-30")!!.week().last().toString())
        assertNull(Day.parse("2026-02-30")); assertNull(Day.parse("ayer"))
    }

    @Test fun pagesGoBothWays() {
        val anchor = Day.parse("2026-12-30")!!
        for (span in CalendarSpan.entries) assertEquals(PAGER_ANCHOR, pageForDay(span, anchor, anchor))
        assertEquals(PAGER_ANCHOR + 1, pageForDay(CalendarSpan.Week, anchor, Day.parse("2027-01-04")!!))
        assertEquals("2027-01-04", dayForPage(CalendarSpan.Week, anchor, PAGER_ANCHOR + 1).toString())
        assertEquals("2027-01-01", dayForPage(CalendarSpan.Month, anchor, PAGER_ANCHOR + 1).toString())
        assertEquals("2025-12-01", dayForPage(CalendarSpan.Month, anchor, PAGER_ANCHOR - 12).toString())
        assertEquals("2026-12-29", dayForPage(CalendarSpan.Day, anchor, PAGER_ANCHOR - 1).toString())
    }

    @Test fun millisRespectTheZone() {
        val zone = TimeZone.getTimeZone("America/Mexico_City"); val day = Day.parse("2026-12-30")!!
        assertEquals(1_798_653_600_000L, day.millis(12, 0, zone)); assertEquals(day, Day.of(day.millis(23, 59, zone), zone))
    }

    @Test fun dragSnapsToSteps() { assertEquals(0, stepsOf(9f, 20f)); assertEquals(1, stepsOf(11f, 20f)); assertEquals(-2, stepsOf(-37f, 20f)); assertTrue(stepsOf(0f, 20f) == 0) }
}
