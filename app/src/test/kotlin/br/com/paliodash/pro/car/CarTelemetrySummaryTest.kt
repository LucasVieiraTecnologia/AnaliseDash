package br.com.paliodash.pro.car

import br.com.paliodash.pro.domain.EcoSnapshot
import br.com.paliodash.pro.domain.HealthLevel
import br.com.paliodash.pro.domain.HealthReading
import br.com.paliodash.pro.domain.RadarApproach
import br.com.paliodash.pro.domain.RadarPoint
import br.com.paliodash.pro.domain.RadarType
import br.com.paliodash.pro.domain.Stage
import br.com.paliodash.pro.domain.VehicleHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CarTelemetrySummaryTest {
    @Test fun dashboardRowsAlwaysFitPaneTemplateLimitAndShowLiveReadings() {
        val health = VehicleHealth(
            level = HealthLevel.NORMAL,
            reason = "Temperatura, rotação e tensão disponíveis",
            speed = HealthReading(80.0, 0, "ECU"),
            rpm = HealthReading(2450.0, 0, "ECU"),
            temperature = HealthReading(91.0, 0, "ECU"),
            voltage = HealthReading(13.8, 0, "ECU"),
            eco = EcoSnapshot(
                instant = 12.1,
                hourly = 6.6,
                average = 11.4,
                km = 4.2,
                price = 6.0,
                perKm = 0.52,
                liters = 0.37,
                coveredKm = 4.2,
            ),
        )
        val rows = CarTelemetryFormatter.dashboardRows(
            stage = Stage.LIVE,
            health = health,
            gpsSpeedKmh = 79,
            approach = null,
            mirrored = false,
        )
        assertEquals(4, rows.size)
        assertTrue(rows.all { it.title.isNotBlank() })
        assertTrue(rows[0].title.contains("80 km/h (ECU)"))
        assertTrue(rows[1].title.contains("91 °C"))
        assertTrue(rows[2].title.contains("11,4 km/L"))
        assertEquals(HealthLevel.NORMAL.label, rows[3].title)
    }

    @Test fun dashboardHighlightsRadarApproachAndFallsBackToGpsSpeed() {
        val radar = RadarApproach(
            point = RadarPoint("1", -19.9, -43.9, RadarType.SPEED, "Av. Afonso Pena", "Centro", 60),
            distanceMeters = 240,
            speedKmh = 72,
        )
        val rows = CarTelemetryFormatter.dashboardRows(
            stage = Stage.IDLE,
            health = VehicleHealth(),
            gpsSpeedKmh = 72,
            approach = radar,
            mirrored = false,
        )
        assertEquals(4, rows.size)
        assertTrue(rows[0].title.contains("72 km/h (GPS)"))
        assertTrue(rows[3].title.contains("240 m"))
        assertTrue(rows[3].detail!!.contains("Acima do limite"))
    }

    @Test fun radarRowsAlwaysFitPaneTemplateLimit() {
        val rows = CarTelemetryFormatter.radarRows(
            statusLabel = "Monitorando radares à frente",
            gpsSpeedKmh = 58,
            approach = null,
            pointCount = 473,
        )
        assertEquals(4, rows.size)
        assertTrue(rows.all { it.title.isNotBlank() })
        assertTrue(rows[1].title.contains("58 km/h"))
        assertTrue(rows[2].title.contains("Nenhum radar"))
        assertTrue(rows[3].title.contains("473 pontos"))
    }
}
