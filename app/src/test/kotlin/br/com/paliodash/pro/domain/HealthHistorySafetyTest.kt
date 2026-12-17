package br.com.paliodash.pro.domain

import org.junit.Assert.assertTrue
import org.junit.Test

class HealthHistorySafetyTest {
    @Test fun ignoresColdStartVoltageWhenReadingMissingFromTelemetryMap() {
        val history = HealthHistory()
        val health = VehicleHealth(
            level = HealthLevel.WARMING,
            temperature = HealthReading(30.0, 0, "ECU"),
            rpm = HealthReading(900.0, 0, "ECU"),
            voltage = HealthReading(13.8, 0, "Adaptador (ATRV)"),
        )
        val driving = DrivingContext(phase = EnginePhase.STARTED, runtimeSeconds = 2)
        history.collect(now = 5_000L, health = health, data = Telemetry(), driving = driving)
        assertTrue(history.events().isEmpty())
    }
}
