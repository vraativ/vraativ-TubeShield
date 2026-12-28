package com.tubeshield.app

import com.tubeshield.app.data.AppSettings
import com.tubeshield.app.theme.AppThemeMode
import com.tubeshield.app.theme.ThemeEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeSystemTest {

    @Test
    fun lightThemeTokensMatchSpec() {
        val t = ThemeEngine.tokens(AppThemeMode.LIGHT)
        assertEquals(0xFFF4F5F7.toInt(), t.background)
        assertEquals(0xFFFFFFFF.toInt(), t.surface)
        assertEquals(0xFFEEF0F3.toInt(), t.surfaceSecondary)
        assertEquals(0xFF202938.toInt(), t.textPrimary)
        assertEquals(0xFF737D8B.toInt(), t.textSecondary)
        assertEquals(0xFF315F50.toInt(), t.accent)
        assertEquals(0xFFD9DEE8.toInt(), t.border)
    }

    @Test
    fun darkThemeTokensMatchSpec() {
        val t = ThemeEngine.tokens(AppThemeMode.DARK)
        assertEquals(0xFF11151E.toInt(), t.background)
        assertEquals(0xFF1D2430.toInt(), t.surface)
        assertEquals(0xFF283345.toInt(), t.surfaceSecondary)
        assertEquals(0xFFF4F6FA.toInt(), t.textPrimary)
        assertEquals(0xFFAAB5C6.toInt(), t.textSecondary)
        assertEquals(0xFF668CB9.toInt(), t.accent)
        assertEquals(0xFF354257.toInt(), t.border)
    }

    @Test
    fun goldThemeTokensMatchSpec() {
        val t = ThemeEngine.tokens(AppThemeMode.GOLD)
        assertEquals(0xFF100F0B.toInt(), t.background)
        assertEquals(0xFF1C1911.toInt(), t.surface)
        assertEquals(0xFF302719.toInt(), t.surfaceSecondary)
        assertEquals(0xFFF8F0D9.toInt(), t.textPrimary)
        assertEquals(0xFFC9B77D.toInt(), t.textSecondary)
        assertEquals(0xFFD6AD48.toInt(), t.accent)
        assertEquals(0xFF69542D.toInt(), t.border)
    }

    @Test
    fun themeModeMappingPreservesSavedPreferences() {
        assertEquals(
            AppThemeMode.LIGHT,
            AppThemeMode.fromSettings(AppSettings(darkModeEnabled = false, goldenThemeEnabled = false))
        )
        assertEquals(
            AppThemeMode.DARK,
            AppThemeMode.fromSettings(AppSettings(darkModeEnabled = true, goldenThemeEnabled = false))
        )
        assertEquals(
            AppThemeMode.GOLD,
            AppThemeMode.fromSettings(AppSettings(darkModeEnabled = true, goldenThemeEnabled = true))
        )
        assertEquals(
            AppThemeMode.GOLD,
            AppThemeMode.fromSettings(AppSettings(darkModeEnabled = false, goldenThemeEnabled = true))
        )
    }

    @Test
    fun allThreeThemesHaveDistinctIdentities() {
        val light = ThemeEngine.LIGHT_TOKENS
        val dark = ThemeEngine.DARK_TOKENS
        val gold = ThemeEngine.GOLD_TOKENS

        assertNotEquals(light.background, dark.background)
        assertNotEquals(dark.background, gold.background)
        assertNotEquals(light.background, gold.background)

        assertNotEquals(light.surface, dark.surface)
        assertNotEquals(dark.surface, gold.surface)
        assertNotEquals(light.surface, gold.surface)

        assertNotEquals(light.accent, dark.accent)
        assertNotEquals(dark.accent, gold.accent)
        assertNotEquals(light.accent, gold.accent)

        assertNotEquals(light.border, dark.border)
        assertNotEquals(dark.border, gold.border)
        assertNotEquals(light.border, gold.border)
    }

    @Test
    fun readableContrastAcrossAllThreeThemes() {
        listOf(AppThemeMode.LIGHT, AppThemeMode.DARK, AppThemeMode.GOLD).forEach { mode ->
            val t = ThemeEngine.tokens(mode)
            val primaryOnBg = ThemeEngine.contrastRatio(t.textPrimary, t.background)
            val primaryOnSurface = ThemeEngine.contrastRatio(t.textPrimary, t.surface)
            val onAccentRatio = ThemeEngine.contrastRatio(t.onAccent, t.accent)
            val secondaryOnSurface = ThemeEngine.contrastRatio(t.textSecondary, t.surface)

            assertTrue("$mode primary text on background contrast too low: $primaryOnBg", primaryOnBg >= 12.0)
            assertTrue("$mode primary text on surface contrast too low: $primaryOnSurface", primaryOnSurface >= 12.0)
            assertTrue("$mode onAccent text on accent contrast too low: $onAccentRatio", onAccentRatio >= 4.5)
            assertTrue("$mode secondary text on surface contrast too low: $secondaryOnSurface", secondaryOnSurface >= 4.0)
        }
    }

    @Test
    fun colorUtilitiesWorkAccurately() {
        val semi = ThemeEngine.withAlpha(0xFF315F50.toInt(), 128)
        assertEquals(0x80315F50.toInt(), semi)

        val mid = ThemeEngine.blendColors(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0.5f)
        val r = (mid ushr 16) and 0xFF
        val g = (mid ushr 8) and 0xFF
        val b = mid and 0xFF
        assertTrue(r in 126..129)
        assertTrue(g in 126..129)
        assertTrue(b in 126..129)
    }
}
