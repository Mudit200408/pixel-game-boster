package com.pixel.gamebooster.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class RefreshRateUtilsTest {
    @Test
    fun `selectMaxRefreshRate returns highest supported rate including above 120Hz`() {
        assertEquals(144, RefreshRateUtils.selectMaxRefreshRate(listOf(60, 90, 120, 144)))
        assertEquals(165, RefreshRateUtils.selectMaxRefreshRate(listOf(60, 120, 165)))
    }

    @Test
    fun `selectMaxRefreshRate handles standard and lower max rates`() {
        assertEquals(120, RefreshRateUtils.selectMaxRefreshRate(listOf(60, 90, 120)))
        assertEquals(90, RefreshRateUtils.selectMaxRefreshRate(listOf(60, 90)))
    }

    @Test
    fun `selectMaxRefreshRate falls back when no valid rates exist`() {
        assertEquals(120, RefreshRateUtils.selectMaxRefreshRate(emptyList()))
        assertEquals(120, RefreshRateUtils.selectMaxRefreshRate(listOf(0, -1)))
    }
}
