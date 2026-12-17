package ru.sodovaya.volty.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HistoryGpsDiagnosticsTest {
    @Test
    fun rendersEventsInAppendOrderWithUtcTimestamps() {
        var now = 0L
        val diagnostics = HistoryGpsDiagnostics { now += 1_000L; now }

        diagnostics.record(HistoryGpsEvent.CONNECTED)
        diagnostics.record(HistoryGpsEvent.FIRST_FIX)
        diagnostics.record(HistoryGpsEvent.RELEASED)

        assertEquals(
            "History GPS diagnostics (UTC)\n" +
                "1970-01-01T00:00:01Z CONNECTED\n" +
                "1970-01-01T00:00:02Z FIRST_FIX\n" +
                "1970-01-01T00:00:03Z RELEASED",
            diagnostics.render(),
        )
    }

    @Test
    fun retainsOnlyTheMostRecent64Events() {
        var now = 0L
        val diagnostics = HistoryGpsDiagnostics { ++now }

        repeat(70) { diagnostics.record(HistoryGpsEvent.RETRY) }

        val lines = diagnostics.render().lines().drop(1)
        assertEquals(64, lines.size)
        assertEquals("1970-01-01T00:00:00.007Z RETRY", lines.first())
        assertEquals("1970-01-01T00:00:00.070Z RETRY", lines.last())
        assertFalse(lines.any { it.contains("00:00:00.006Z") })
    }

    @Test
    fun exportsOnlyFixedEventNamesAndUtcTimes() {
        val diagnostics = HistoryGpsDiagnostics { 0L }
        val events = listOf(
            HistoryGpsEvent.NO_PERMISSION,
            HistoryGpsEvent.LOCATION_DISABLED,
            HistoryGpsEvent.SERVICE_REJECTED,
            HistoryGpsEvent.CLEANUP_FAILED,
        )

        events.forEach(diagnostics::record)

        val rendered = diagnostics.render()
        events.forEach { event -> assertTrue(rendered.contains(" ${event.name}")) }
        assertFalse(rendered.contains("latitude"))
        assertFalse(rendered.contains("longitude"))
        assertTrue(rendered.lines().drop(1).all { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}T.*Z [A-Z_]+")) })
    }
}
