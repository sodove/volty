package ru.sodovaya.volty.presentation.common

import kotlin.test.Test
import kotlin.test.assertEquals

class CellGridColumnsTest {
    @Test fun fortyCellsFitFourAcrossAndNarrowScreensRespectScaledText() {
        assertEquals(4, cellGridColumns(344f, 1f, compact = true, count = 40))
        assertEquals(2, cellGridColumns(284f, 1.3f, compact = true, count = 40))
        assertEquals(2, cellGridColumns(284f, 1.3f, compact = false, count = 40))
        assertEquals(1, cellGridColumns(120f, 1.7f, compact = false, count = 40))
    }

    @Test fun branchDetailsAllowLargerNumbersAndLandscapeUsesAvailableSpace() {
        assertEquals(8, cellGridColumns(722f, 1f, compact = false, count = 40))
        assertEquals(4, cellGridColumns(366f, 1f, compact = false, count = 20))
        assertEquals(3, cellGridColumns(304f, 1f, compact = false, count = 15))
    }
}
