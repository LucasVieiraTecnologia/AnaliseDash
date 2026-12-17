package br.com.paliodash.pro.data.obd

import br.com.paliodash.pro.data.ai.Anthropic
import br.com.paliodash.pro.data.ai.DiagnosisInput
import br.com.paliodash.pro.domain.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ProTelemetryTest {
    @Test fun attemptsLegacyVinWhenCapabilityBitmapIsMissing() = runBlocking {
        val identification = VehicleIdentification("A5")
        val vin = "9BD17164LB1234567"
        val vinHex = vin.map { "%02X".format(it.code) }.joinToString("")
        assertNull(identification.advance { command, _ ->
            assertEquals("0900", command)
            ElmParser.parse(command, "NO DATA")
        })
        val identity = identification.advance { command, _ ->
            assertEquals("0902", command)
            ElmParser.parse(command, "490201$vinHex")
        }
        assertEquals(vin, identity?.vin)
    }

    @Test fun readsVinFromIsoTpAndNumberedLegacyReplies() {
        val vin = "9BD17164LB1234567"
        fun hex(text: String) = text.map { "%02X".format(it.code) }.joinToString("")
        val packed = "490201" + hex(vin)
        val can = "014\r0:${packed.take(12)}\r1:${packed.drop(12).take(14)}\r2:${packed.drop(26)}"
        assertEquals(vin, VehicleIdentifier.vin(ElmParser.parse("0902", can)))
        val legacy = vin.chunked(4).mapIndexed { n, p -> "49020${n + 1}${hex(p)}" }.joinToString("\r")
        assertEquals(vin, VehicleIdentifier.vin(ElmParser.parse("0902", legacy)))
        assertNull(VehicleIdentifier.vin(ElmParser.parse("0902", can.substringBefore("\r2:"))))
        assertNull(VehicleIdentifier.vin(ElmParser.parse("0902", "NO DATA")))
    }

    @Test fun pendingCodesAndFreezeFrameAreDecodedIndependently() {
        val reply = ElmParser.parse("07", "47010301")
        assertEquals(setOf("P0301"), storedCodes(reply, "47"))
        val multi = ElmParser.parse("07", "008\r0:4703030103\r1:020304")
        assertEquals(setOf("P0301", "P0302", "P0304"), storedCodes(multi, "47"))
        assertEquals(90.0, decodeFreezeFrame(ElmParser.parse("020500", "42050082"), 5)!!, 0.0)
        assertNull(decodeFreezeFrame(ElmParser.parse("020500", "42050182"), 5))
    }

    @Test fun deduplicatesSamplesAndUsesOnlyHotIdleMapAndClosedLoopLambda() {
        val stats = TripAggregator()
        for (n in 0..20) {
            val at = n * 1_000L
            val map = if (n < 10) 35.0 else 75.0
            val speed = if (n < 10) 0.0 else 50.0
            val values = mapOf(Signal.RPM to 800.0, Signal.SPEED to speed, Signal.ECT to 90.0,
                Signal.MAP to map, Signal.LAMBDA_B1S1 to if (n % 2 == 0) 0.2 else 0.7, Signal.FUEL_LOOP to 2.0)
            val entry = AggregateInput(at, Telemetry(values.mapValues { Reading(it.value, at) }),
                DrivingContext(), ObdEvidence(pending = setOf("P0301")))
            stats.ingest(entry)
            stats.ingest(entry)
        }
        val result = stats.summary(20, TripTotals())
        assertEquals(21, result.ranges.getValue("map_kpa").readings)
        assertEquals(35.0, result.hotIdleMap!!.average, 0.0)
        assertEquals(60.0, result.lambdaCrossingsPerMinuteObserved!!, 0.0)
        assertEquals(listOf("P0301"), result.pendingDtcs)
        assertTrue("pending_dtc_found" in result.events)
        val user = Anthropic.compactInput(DiagnosisInput(FactoryVehicle.STRADA.title,
            "ETANOL", emptyList(), "viagem", result)).toString()
        assertTrue(user.contains("map_lenta_quente_kpa"))
        assertFalse(user.contains("observedAtMs"))
        assertFalse(user.contains("VIN"))
    }

    @Test fun differentDisplacementsDoNotUseThePalioCalculation() {
        val data = Telemetry(mapOf(Signal.RPM to Reading(2000.0, 0), Signal.MAP to Reading(45.0, 0),
            Signal.IAT to Reading(25.0, 0)))
        val palio = data.tripSample(0, FuelSetup(displacementCc = FactoryVehicle.PALIO.displacementCc)).litersPerHour!!
        val strada = data.tripSample(0, FuelSetup(displacementCc = FactoryVehicle.STRADA.displacementCc)).litersPerHour!!
        val argo = data.tripSample(0, FuelSetup(displacementCc = FactoryVehicle.ARGO.displacementCc)).litersPerHour!!
        assertTrue(strada > argo && argo > palio)
    }
}
