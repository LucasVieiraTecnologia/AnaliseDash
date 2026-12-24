package br.com.paliodash.pro.domain

import br.com.paliodash.pro.data.ai.diagnosticJson
import org.junit.Assert.*
import org.junit.Test

class VehicleHealthTest {
    @Test fun mirrorSerializesFreshSpeedAndReadsSnapshotsFromVersion054() {
        val health = evaluate(1_000, mapOf(Signal.SPEED to Reading(42.0, 500)), Heat.NORMAL)
        assertEquals(HealthReading(42.0, 0, "ECU"), health.speed)
        val snapshot = diagnosticJson.encodeToString(VehicleHealth.serializer(), health)
        assertEquals(health, diagnosticJson.decodeFromString(VehicleHealth.serializer(), snapshot))

        val previousSnapshot = """{"level":"WARMING","reason":"Motor em aquecimento","rpm":{"value":810.0,"ageSeconds":1,"source":"ECU"}}"""
        val previous = diagnosticJson.decodeFromString(VehicleHealth.serializer(), previousSnapshot)
        assertEquals(HealthLevel.WARMING, previous.level)
        assertEquals(HealthReading(810.0, 1, "ECU"), previous.rpm)
        assertNull(previous.speed)
    }

    @Test fun expiredSpeedDoesNotReachTheMirror() {
        val health = evaluate(8_000, mapOf(Signal.SPEED to Reading(42.0, 500)), Heat.NORMAL)
        assertNull(health.speed)
    }

    @Test fun heatAlarmGoesUnknownWhenTemperatureExpires() {
        val health = evaluate(10_000, mapOf(
            Signal.ECT to Reading(107.0, 1_000),
            Signal.RPM to Reading(800.0, 10_000), Signal.ADAPTER_VOLTAGE to Reading(14.1, 10_000),
        ), Heat.CRITICAL, previous = Reading(107.0, 1_000))
        assertEquals(HealthLevel.LIMITED, health.level)
        assertNull(health.temperature)
        assertTrue(health.coverage!!.contains("107 °C há 9 s"))
        assertEquals("Adaptador (ATRV)", health.voltage?.source)
    }

    @Test fun existingConfirmedCodeAlertsAndKeepsPartialCoverage() {
        val health = evaluate(1_000, emptyMap(), Heat.NORMAL,
            evidence = ObdEvidence(setOf("P0300"), confirmedAtMs = 1_000))
        assertEquals(HealthLevel.ATTENTION, health.level)
        assertEquals("P0300", health.confirmed)
        assertEquals("Ainda não consultado", health.pending)
        assertNotNull(health.coverage)
    }

    @Test fun noResponseIsDifferentFromEmptyAndColdEngineWarmsNormally() {
        val health = evaluate(1_000, mapOf(Signal.ECT to Reading(45.0, 1_000),
            Signal.RPM to Reading(850.0, 1_000), Signal.ECU_VOLTAGE to Reading(14.2, 1_000)),
            Heat.NORMAL, evidence = ObdEvidence(emptySet(), confirmedAtMs = 1_000, pendingAtMs = 1_000))
        assertEquals(HealthLevel.WARMING, health.level)
        assertEquals("Sem códigos registrados", health.confirmed)
        assertEquals("Sem resposta válida", health.pending)
    }

    @Test fun learnedTrendRequiresRepeatedChangesAtSimilarTemperatureAndSameSourceAndFuel() {
        fun trip(value: Double, temperature: Double = 30.0, source: String = "ECU", fuel: String = "ETHANOL") =
            HealthComparison(fuel, ComparisonReading(value, temperature, source), null)
        val baseline = List(5) { trip(6.0) }
        val recent = List(3) { trip(13.0) }
        assertNotNull(historyNotice(recent + baseline, "ETHANOL"))
        assertNull(historyNotice(recent.take(2) + baseline, "ETHANOL"))
        assertNull(historyNotice(recent + List(5) { trip(6.0, source = "Adaptador") }, "ETHANOL"))
        assertNull(historyNotice(recent + List(5) { trip(6.0, temperature = 45.0) }, "ETHANOL"))
        assertNull(historyNotice(recent + baseline, "GASOLINE"))
    }

    @Test fun obdBr1MinimalReportsAccurateCoverageAndNotWaitingForTemperature() {
        val health = evaluate(
            now = 1_000,
            readings = mapOf(Signal.MIL to Reading(0.0, 1_000), Signal.ADAPTER_VOLTAGE to Reading(14.0, 1_000)),
            heat = Heat.NORMAL,
            supportedPids = setOf(0x01),
        )
        assertEquals(HealthLevel.LIMITED, health.level)
        assertTrue(health.coverage!!.contains("OBDBr-1 K-Line ativo"))
        assertFalse(health.coverage!!.contains("Aguardando temperatura da ECU"))
    }

    private fun evaluate(now: Long, readings: Map<Signal, Reading>, heat: Heat,
        previous: Reading? = null, evidence: ObdEvidence = ObdEvidence(),
        supportedPids: Set<Int> = emptySet()) =
        evaluateHealth(MonitorState(stage = Stage.LIVE, telemetry = Telemetry(readings)), now,
            DrivingContext(), evidence, heat, previous, null, null, supportedPids)
}
