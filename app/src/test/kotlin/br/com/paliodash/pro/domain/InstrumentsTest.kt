package br.com.paliodash.pro.domain

import org.junit.Assert.*
import org.junit.Test

class InstrumentsTest {
    @Test fun obeysStoppedEcu() {
        val data = VehicleHealth(speed = HealthReading(0.0,0,"ECU")).instruments(46)
        assertEquals(0,data.speed)
        assertFalse(data.gps)
    }
    @Test fun noGpsInDemo() {
        assertNull(VehicleHealth(simulation=true).instruments(78).speed)
    }
    @Test fun noInventedReadings() {
        assertEquals(Instruments(null,false,null,null,null),VehicleHealth().instruments(null))
        assertNull(VehicleHealth().instruments(-1).speed)
    }
    @Test fun gpsIsIdentified() {
        val data = VehicleHealth().instruments(71)
        assertTrue(data.gps)
        assertEquals(71,data.speed)
    }
    @Test fun compactAndWideScreens() {
        for (width in listOf(320,360,412,432)) assertFalse(widePanel(width.toFloat(),1f))
        for (width in listOf(480,600,800,1024,1280)) assertTrue(widePanel(width.toFloat(),1f))
        assertFalse(widePanel(600f,1.5f))
    }
    @Test fun scaleClipsOnlyDrawing() {
        assertEquals(0f,gaugeFill(null,10,16))
        assertEquals(0f,gaugeFill(8.0,10,16))
        assertEquals(0.5f,gaugeFill(13.0,10,16))
        assertEquals(1f,gaugeFill(17.0,10,16))
        assertEquals(0f,gaugeFill(Double.NaN,10,16))
    }
    @Test fun alertTonesFollowAppThresholds() {
        assertEquals(GaugeTone.NORMAL, temperatureTone(null))
        assertEquals(GaugeTone.NORMAL, temperatureTone(99))
        assertEquals(GaugeTone.ATTENTION, temperatureTone(100))
        assertEquals(GaugeTone.ATTENTION, temperatureTone(104))
        assertEquals(GaugeTone.CRITICAL, temperatureTone(105))

        assertEquals(GaugeTone.NORMAL, voltageTone(null, 900))
        assertEquals(GaugeTone.NORMAL, voltageTone(Double.NaN, 900))
        assertEquals(GaugeTone.NORMAL, voltageTone(12.0, 0))
        assertEquals(GaugeTone.NORMAL, voltageTone(12.0, null))
        assertEquals(GaugeTone.CRITICAL, voltageTone(12.1, 850))
        assertEquals(GaugeTone.ATTENTION, voltageTone(12.6, 850))
        assertEquals(GaugeTone.NORMAL, voltageTone(13.8, 850))
        assertEquals(GaugeTone.NORMAL, voltageTone(14.8, 850))
        assertEquals(GaugeTone.CRITICAL, voltageTone(14.9, 0))
    }

    @Test fun mirroredGpsSpeedUsesGpsFlagWithoutOverridingEcuZero() {
        val mirrored = VehicleHealth(speed = HealthReading(54.0, 0, "GPS Galaxy")).instruments(null)
        assertEquals(54, mirrored.speed)
        assertTrue(mirrored.gps)

        val demoMirrored = VehicleHealth(simulation = true, speed = HealthReading(54.0, 0, "GPS Galaxy")).instruments(null)
        assertNull(demoMirrored.speed)
        assertFalse(demoMirrored.gps)

        val ecuStopped = VehicleHealth(speed = HealthReading(0.0, 0, "ECU")).instruments(54)
        assertEquals(0, ecuStopped.speed)
        assertFalse(ecuStopped.gps)
    }
}
