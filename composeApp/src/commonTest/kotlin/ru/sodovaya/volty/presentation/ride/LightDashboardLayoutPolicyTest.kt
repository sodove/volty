package ru.sodovaya.volty.presentation.ride

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LightDashboardLayoutPolicyTest {
    @Test
    fun short_landscape_uses_the_combined_header() {
        assertTrue(lightDashboardShortLandscape(1000f, 332f))
        assertFalse(lightDashboardShortLandscape(332f, 1000f))
        assertFalse(lightDashboardShortLandscape(800f, 800f))
        assertFalse(lightDashboardShortLandscape(900f, 600f))
    }

    @Test
    fun narrow_or_large_text_uses_two_columns_for_full_metric_labels() {
        assertEquals(2, lightTelemetryColumns(332f, 1.3f))
        assertEquals(2, lightTelemetryColumns(411f, 1.3f))
        assertEquals(4, lightTelemetryColumns(411f, 1f))
        assertEquals(4, lightTelemetryColumns(1000f, 1.3f))
    }
}
