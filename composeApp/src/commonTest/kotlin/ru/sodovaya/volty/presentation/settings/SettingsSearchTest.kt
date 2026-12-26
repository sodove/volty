package ru.sodovaya.volty.presentation.settings

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsSearchTest {
    @Test
    fun matchesLocalizedTitleSummaryAndSubtopicsWithoutCaseSensitivity() {
        val fields = listOf("Микрофон", "Обработка речи", "Шумоподавление, усиление")
        assertTrue(settingsSearchMatches("МИКРО", fields))
        assertTrue(settingsSearchMatches("речи усиление", fields))
        assertTrue(settingsSearchMatches("шумоподавление", fields))
        assertFalse(settingsSearchMatches("речи батарея", fields))
    }

    @Test
    fun ignoresWhitespaceAndTreatsRussianYoAsE() {
        assertTrue(settingsSearchMatches("  ПОДСВЕТКА   экрана ", listOf("Подсвётка", "Экрана")))
        assertFalse(settingsSearchMatches("  \t ", listOf("Настройки")))
        assertFalse(settingsSearchMatches("звук", emptyList()))
    }
}
