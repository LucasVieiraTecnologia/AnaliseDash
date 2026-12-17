package br.com.paliodash.pro.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarTrackerTest {
    private val lat = -19.901045
    private val lon = -43.9938877
    private val point = RadarPoint("1754", lat, lon, RadarType.SPEED, "Av. João XXIII", null, 50)
    private val approachFromSouth = RadarFix(lat - .002, lon, 5.0, 16.0, 0.0, 1_000)

    private fun approach(tracker: RadarTracker): RadarApproach? {
        assertNull(tracker.update(approachFromSouth.copy(latitude = lat - .0023)))
        return tracker.update(approachFromSouth.copy(elapsedMillis = 3_000))
    }

    @Test
    fun alertsAheadWithDistanceAndLimit() {
        val tracker = RadarTracker(listOf(point))
        val approach = requireNotNull(approach(tracker))
        assertEquals("1754", approach.point.id)
        assertEquals(222, approach.distanceMeters)
        assertEquals(58, approach.speedKmh)
        assertTrue(approach.overLimit)
    }

    @Test
    fun rejectsBehindAcrossAndLowQualityFixes() {
        fun assertRejected(first: RadarFix, next: RadarFix) {
            val tracker = RadarTracker(listOf(point))
            assertNull(tracker.update(first.copy(latitude = first.latitude - .0003)))
            assertNull(tracker.update(next.copy(elapsedMillis = 3_000)))
        }
        val wrongHeading = approachFromSouth.copy(heading = 180.0)
        assertRejected(wrongHeading, wrongHeading)
        val parallel = approachFromSouth.copy(longitude = lon + .00045)
        assertRejected(parallel, parallel)
        assertRejected(approachFromSouth, approachFromSouth.copy(speedMps = 0.0))
        assertRejected(approachFromSouth, approachFromSouth.copy(accuracyMeters = 70.0))
    }

    @Test
    fun rejectsRadarWhenDistanceGrowsEvenIfReportedHeadingPointsAtIt() {
        val tracker = RadarTracker(listOf(point))
        assertNull(tracker.update(approachFromSouth.copy(latitude = lat - .0017)))
        assertNull(tracker.update(approachFromSouth.copy(elapsedMillis = 3_000)))
    }

    @Test
    fun doesNotReadGpsNoiseOrOldFixesAsApproach() {
        val tracker = RadarTracker(listOf(point))
        assertNull(tracker.update(approachFromSouth))
        assertNull(tracker.update(approachFromSouth.copy(latitude = lat - .00198, elapsedMillis = 2_000)))
        assertNull(tracker.update(approachFromSouth.copy(latitude = lat - .0016, elapsedMillis = 10_000)))
        assertNull(tracker.update(approachFromSouth.copy(latitude = lat - .0014, elapsedMillis = 10_000)))
        assertEquals(point, tracker.update(approachFromSouth.copy(latitude = lat - .0013, elapsedMillis = 12_000))?.point)
    }

    @Test
    fun clearsApproachAfterTurningAroundWhileGpsBearingStillPointsAtRadar() {
        val tracker = RadarTracker(listOf(point))
        fun fix(metersSouth: Double, millis: Long) =
            approachFromSouth.copy(latitude = lat - metersSouth / 111_195.0, elapsedMillis = millis)

        assertNull(tracker.update(fix(300.0, 1_000)))
        assertEquals(point, tracker.update(fix(270.0, 3_000))?.point)
        assertEquals(point, tracker.update(fix(240.0, 4_000))?.point)
        assertNull(tracker.update(fix(260.0, 5_000)))
        assertNull(tracker.update(fix(280.0, 6_000)))
    }

    @Test
    fun retainsApproachDuringSmallGpsJitter() {
        val tracker = RadarTracker(listOf(point))
        assertNull(tracker.update(approachFromSouth.copy(latitude = lat - .0025)))
        assertEquals(point, tracker.update(approachFromSouth.copy(elapsedMillis = 3_000))?.point)
        assertEquals(point, tracker.update(
            approachFromSouth.copy(latitude = lat - .00203, elapsedMillis = 4_000),
        )?.point)
    }

    @Test
    fun infersCourseAcrossSeveralFixesWithoutHeading() {
        val tracker = RadarTracker(listOf(point))
        val first = approachFromSouth.copy(heading = null, accuracyMeters = 18.0)
        assertNull(tracker.update(first))
        assertNull(tracker.update(first.copy(latitude = first.latitude + .0001, elapsedMillis = 2_000)))
        assertEquals(point, tracker.update(first.copy(latitude = first.latitude + .0002, elapsedMillis = 3_000))?.point)
        tracker.clearTrack()
        assertNull(tracker.update(first.copy(elapsedMillis = 20_000)))
    }

    @Test
    fun avoidsRepeatingForNearbyLanesAndRearmsAfterLeaving() {
        val tracker = RadarTracker(listOf(point))
        val approach = requireNotNull(approach(tracker))
        assertTrue(tracker.shouldAnnounce(approach, 3_000))
        val adjacent = approach.copy(point = point.copy(id = "other-lane", longitude = lon + .0001))
        assertFalse(tracker.shouldAnnounce(adjacent, 12_000))
        tracker.update(approachFromSouth.copy(latitude = lat + .01, elapsedMillis = 60_000))
        assertTrue(tracker.shouldAnnounce(approach, 120_000))
    }

    @Test
    fun providesAlertsForNonSpeedEquipmentWithoutLimit() {
        for (type in RadarType.entries.filter { it != RadarType.SPEED }) {
            val radar = point.copy(type = type, limitKmh = null)
            val approach = requireNotNull(approach(RadarTracker(listOf(radar))))
            assertEquals(type, approach.point.type)
            assertFalse(approach.overLimit)
        }
    }

    @Test
    fun ignoresDistantPointsWithoutMissingNearbyApproach() {
        val farNorth = point.copy(id = "far-n", latitude = lat + 0.05)
        val farEast = point.copy(id = "far-e", longitude = lon + 0.05)
        val tracker = RadarTracker(listOf(farNorth, farEast, point))
        val found = requireNotNull(approach(tracker))
        assertEquals(point.id, found.point.id)
    }
}
