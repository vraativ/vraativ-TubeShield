package com.tubeshield.app

import com.tubeshield.app.util.Formatters
import org.junit.Assert.assertEquals
import org.junit.Test

class FormattersTest {

    @Test
    fun formatsCountsCorrectly() {
        assertEquals("0", Formatters.formatCount(0))
        assertEquals("42", Formatters.formatCount(42))
        assertEquals("1,250", Formatters.formatCount(1250))
        assertEquals("12.3K", Formatters.formatCount(12345))
        assertEquals("1.5M", Formatters.formatCount(1_500_000))
    }

    @Test
    fun formatsDurationsCorrectly() {
        assertEquals("0s", Formatters.formatDuration(0.0))
        assertEquals("45s", Formatters.formatDuration(45.2))
        assertEquals("2m 05s", Formatters.formatDuration(125.0))
        assertEquals("1h 05m", Formatters.formatDuration(3905.0))
        assertEquals("1:05", Formatters.formatDurationShort(65.0))
        assertEquals("22s", Formatters.formatDurationShort(22.0))
    }
}
