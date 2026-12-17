package br.com.paliodash.pro.data.mirror

import br.com.paliodash.pro.data.ai.diagnosticJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarMirrorReadingTest {
    @Test
    fun transfersOnlyDashboardValues() {
        val reading = RadarMirrorReading(true, 55, "1754", 180)
        val serializer = RadarMirrorReading.serializer()
        val body = diagnosticJson.encodeToString(serializer, reading)
        assertEquals("""{"gpsReady":true,"speedKmh":55,"pointId":"1754","distanceMeters":180}""", body)
        assertEquals(reading, diagnosticJson.decodeFromString(serializer, body))
        assertTrue(reading.isValid())
        assertTrue(RadarMirrorReading(false).isValid())
    }

    @Test
    fun acceptsLegacyPeerAndRelaysLocationIssue() {
        val serializer = RadarMirrorReading.serializer()
        val oldPayload = """{"gpsReady":false}"""
        assertEquals(RadarMirrorReading(false), diagnosticJson.decodeFromString(serializer, oldPayload))
        val reading = RadarMirrorReading(false, fixIssue = RadarFixIssue.IMPRECISE)
        assertEquals(reading, diagnosticJson.decodeFromString(serializer, diagnosticJson.encodeToString(serializer, reading)))
        assertTrue(reading.isValid())
        assertFalse(RadarMirrorReading(true, fixIssue = RadarFixIssue.LOCATION_OFF).isValid())
    }

    @Test
    fun rejectsInconsistentOrOutOfRangeValues() {
        assertFalse(RadarMirrorReading(false, speedKmh = 43).isValid())
        assertFalse(RadarMirrorReading(true, pointId = "1754").isValid())
        assertFalse(RadarMirrorReading(true, pointId = "1754", distanceMeters = 900).isValid())
        assertFalse(RadarMirrorReading(true, speedKmh = -1).isValid())
    }
}
