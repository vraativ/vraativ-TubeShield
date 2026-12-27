package com.tubeshield.app

import com.tubeshield.app.ui.ZoomMath
import org.junit.Assert.assertEquals
import org.junit.Test

class ZoomMathTest {

    @Test
    fun clampsScaleWithinBoundsAndHandlesInvalidValues() {
        assertEquals(1.0f, ZoomMath.clampScale(0.5f), 0.001f)
        assertEquals(1.0f, ZoomMath.clampScale(Float.NaN), 0.001f)
        assertEquals(1.8f, ZoomMath.clampScale(1.8f), 0.001f)
        assertEquals(3.0f, ZoomMath.clampScale(5.0f), 0.001f)
    }

    @Test
    fun computesFillScaleForTallPhonesAndStandardScreens() {
        // 16:9 video on a 20:9 landscape screen => fill scale = (20/9)/(16/9) = 1.25x
        assertEquals(1.25f, ZoomMath.computeFillScale(2400f, 1080f, 16f / 9f), 0.01f)
        // 16:9 video on a 16:9 screen => fill scale = 1.0x
        assertEquals(1.0f, ZoomMath.computeFillScale(1920f, 1080f, 16f / 9f), 0.01f)
        // Invalid dimensions fall back safely
        assertEquals(1.25f, ZoomMath.computeFillScale(0f, 1080f, 16f / 9f), 0.01f)
    }

    @Test
    fun snapsNearFitAndFillTargets() {
        assertEquals(1.0f, ZoomMath.snapScale(1.04f, 1.25f), 0.001f)
        assertEquals(1.25f, ZoomMath.snapScale(1.22f, 1.25f), 0.001f)
        assertEquals(1.75f, ZoomMath.snapScale(1.75f, 1.25f), 0.001f)
    }

    @Test
    fun clampsPanRatioAndFormatsZoomLabels() {
        assertEquals(0f, ZoomMath.clampPanRatio(0.3f, 1.0f), 0.001f)
        // At 2.0x scale, maxPan = (2-1)/(2*2) = 0.25
        assertEquals(0.25f, ZoomMath.clampPanRatio(0.8f, 2.0f), 0.001f)
        assertEquals(-0.25f, ZoomMath.clampPanRatio(-0.8f, 2.0f), 0.001f)

        assertEquals("Fit to screen", ZoomMath.formatZoomLabel(1.0f, 1.25f))
        assertEquals("Zoomed to fill", ZoomMath.formatZoomLabel(1.25f, 1.25f))
        assertEquals("1.80×", ZoomMath.formatZoomLabel(1.8f, 1.25f))
    }
}
