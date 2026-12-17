package br.com.paliodash.pro.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class RadarLocationQualityTest {
    @Test
    fun discardsOldAndOutOfOrderLocations() {
        assertEquals(RadarFixQuality.IGNORE, assessRadarFix(10_000, 4_999, 9f, "gps", null, 0, true))
        assertEquals(RadarFixQuality.IGNORE, assessRadarFix(10_000, 9_000, 9f, "gps", "gps", 9_500, true))
    }

    @Test
    fun reportsLowAccuracyOnlyWhenNoUsableFixRemains() {
        assertEquals(RadarFixQuality.IMPRECISE, assessRadarFix(10_000, 9_800, 95f, "fused", null, 0, false))
        assertEquals(RadarFixQuality.IGNORE, assessRadarFix(10_000, 9_800, 95f, "fused", "gps", 9_000, false))
        assertEquals(RadarFixQuality.IMPRECISE, assessRadarFix(10_000, 9_800, Float.NaN, "gps", "gps", 4_800, true))
    }

    @Test
    fun usesFusedWhenNoSatelliteFixAndPromotesFreshSatelliteFix() {
        assertEquals(RadarFixQuality.USABLE, assessRadarFix(10_000, 9_800, 18f, "fused", "gps", 4_800, false))
        assertEquals(RadarFixQuality.USABLE, assessRadarFix(10_000, 9_800, 18f, "fused", null, 0, false))
        assertEquals(RadarFixQuality.USABLE, assessRadarFix(10_000, 9_800, 8f, "gps", "fused", 9_000, true))
        assertEquals(RadarFixQuality.IGNORE, assessRadarFix(10_000, 9_800, 18f, "fused", "gps", 9_000, false))
    }
}
