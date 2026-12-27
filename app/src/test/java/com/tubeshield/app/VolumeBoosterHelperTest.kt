package com.tubeshield.app

import com.tubeshield.app.player.VolumeBoosterHelper
import org.junit.Assert.assertEquals
import org.junit.Test

class VolumeBoosterHelperTest {

    @Test
    fun clampsAndSnapsVolumeBoostPercent() {
        assertEquals(100, VolumeBoosterHelper.normalizePercent(50))
        assertEquals(100, VolumeBoosterHelper.normalizePercent(100))
        assertEquals(125, VolumeBoosterHelper.normalizePercent(124))
        assertEquals(150, VolumeBoosterHelper.normalizePercent(152))
        assertEquals(200, VolumeBoosterHelper.normalizePercent(250))
    }

    @Test
    fun computesGainMultiplierAndFriendlyLabels() {
        assertEquals(1.0f, VolumeBoosterHelper.gainMultiplier(100), 0.001f)
        assertEquals(1.5f, VolumeBoosterHelper.gainMultiplier(150), 0.001f)
        assertEquals(2.0f, VolumeBoosterHelper.gainMultiplier(200), 0.001f)

        assertEquals("Off (100%)", VolumeBoosterHelper.formatBadgeLabel(100))
        assertEquals("145%", VolumeBoosterHelper.formatBadgeLabel(145))
        assertEquals("200% (Max)", VolumeBoosterHelper.formatBadgeLabel(200))

        assertEquals("Normal (100%)", VolumeBoosterHelper.formatToastLabel(100))
        assertEquals("150% (+50%)", VolumeBoosterHelper.formatToastLabel(150))
    }
}
