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

    @Test
    fun computesNativeMillibelsAndWebAudioFallbackGain() {
        assertEquals(0, VolumeBoosterHelper.targetGainMb(100))
        assertEquals(300, VolumeBoosterHelper.targetGainMb(125))
        assertEquals(600, VolumeBoosterHelper.targetGainMb(150))
        assertEquals(900, VolumeBoosterHelper.targetGainMb(175))
        assertEquals(1200, VolumeBoosterHelper.targetGainMb(200))
        assertEquals(1200, VolumeBoosterHelper.targetGainMb(250))

        assertEquals(1.0f, VolumeBoosterHelper.webAudioGainMultiplier(100), 0.001f)
        assertEquals(2.0f, VolumeBoosterHelper.webAudioGainMultiplier(150), 0.001f)
        assertEquals(3.0f, VolumeBoosterHelper.webAudioGainMultiplier(200), 0.001f)
    }
}
