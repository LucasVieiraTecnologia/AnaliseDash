package br.com.paliodash.pro.data.obd

import br.com.paliodash.pro.domain.*
import org.junit.Assert.*
import org.junit.Test

class TripComputerTest {
    @Test fun estimatesFuelWithFourStrokeAirflowAndRejectsStaleInputs() {
        val data = Telemetry(mapOf(Signal.RPM to Reading(2800.0, 1000), Signal.MAP to Reading(48.0, 1000),
            Signal.IAT to Reading(24.0, 1000), Signal.SPEED to Reading(75.0, 1000)))
        val gasoline = data.tripSample(1000, FuelSetup())
        val ethanol = data.tripSample(1000, FuelSetup(fuel = Fuel.ETHANOL))
        assertEquals(3.450, gasoline.litersPerHour!!, 0.015)
        assertTrue(ethanol.litersPerHour!! > gasoline.litersPerHour)
        assertNull(data.tripSample(90_000, FuelSetup()).litersPerHour)
    }

    @Test fun integratesOnlyContinuousIntervalsAndKeepsAverageCoverageAligned() {
        val report = TripTotals().integrate(TripSample(72.0, 4.0), TripSample(72.0, 4.0), 1000, 6.0)
        val partial = report.integrate(TripSample(72.0, null), TripSample(72.0, null), 1000, 6.0)
        assertEquals(0.04, partial.km, 0.000001)
        assertEquals(18.0, partial.average!!, 0.000001)
        assertEquals(4.0 / 3600 * 6, partial.cost, 0.000001)
        assertEquals(partial, partial.integrate(TripSample(72.0, 4.0), TripSample(72.0, 4.0), 9000, 6.0))
    }

    @Test fun suppressesRepeatedAlertsAndAnnouncesOnlyNewCodes() {
        val rules = AlertRules()
        assertEquals(1, rules.update(100.0, 900.0, 13.6, setOf("P0301")).size)
        assertTrue(rules.update(99.5, 900.0, 13.6, null).isEmpty())
        assertEquals(3, rules.update(105.0, 900.0, 12.0, setOf("P0301", "P0420")).size)
        assertTrue(rules.update(104.0, 900.0, 12.3, setOf("P0301", "P0420")).isEmpty())
    }

    @Test fun parsesCanAndLegacyStoredCodes() {
        assertEquals(setOf("P0301", "P0420"), storedCodes(ElmParser.parse("03", "43 02 03 01 04 20")))
        assertEquals(setOf("P0301"), storedCodes(ElmParser.parse("03", "43 03 01 00 00")))
        assertEquals(emptySet<String>(), storedCodes(ElmParser.parse("03", "43 00")))
        assertNull(storedCodes(ElmParser.parse("03", "NO DATA")))
    }

    @Test fun parsesFuelNameSafely() {
        assertEquals(Fuel.GASOLINE, Fuel.fromName("GASOLINE"))
        assertEquals(Fuel.ETHANOL, Fuel.fromName("ETHANOL"))
        assertEquals(Fuel.BLEND, Fuel.fromName("BLEND"))
        assertEquals(Fuel.GASOLINE, Fuel.fromName("VARIABLE"))
        assertEquals(Fuel.GASOLINE, Fuel.fromName("UNKNOWN"))
        assertEquals(Fuel.GASOLINE, Fuel.fromName(null))
    }

    @Test fun supportsDirectFuelRateAndMafVehiclesWhenMapIsAbsent() {
        val direct = Telemetry(mapOf(
            Signal.RPM to Reading(2_000.0, 1_000),
            Signal.SPEED to Reading(60.0, 1_000),
            Signal.FUEL_RATE to Reading(4.8, 1_000),
            Signal.MAF to Reading(10.0, 1_000),
        ))
        assertEquals(4.8, direct.tripSample(1_000, FuelSetup()).litersPerHour!!, 0.0001)
        assertEquals(12.5, direct.tripSample(1_000, FuelSetup()).kmPerLiter!!, 0.0001)

        val mafOnly = Telemetry(mapOf(
            Signal.RPM to Reading(2_200.0, 1_000),
            Signal.SPEED to Reading(80.0, 1_000),
            Signal.MAF to Reading(10.0, 1_000),
        ))
        val gasRate = mafOnly.tripSample(1_000, FuelSetup(fuel = Fuel.GASOLINE)).litersPerHour!!
        val ethRate = mafOnly.tripSample(1_000, FuelSetup(fuel = Fuel.ETHANOL)).litersPerHour!!
        val blendRate = mafOnly.tripSample(1_000, FuelSetup(fuel = Fuel.BLEND, ethanolPercent = 50.0)).litersPerHour!!
        assertEquals(36.0 / (14.7 * 0.745), gasRate, 0.001)
        assertEquals(36.0 / (9.0 * 0.789), ethRate, 0.001)
        assertTrue(ethRate > blendRate && blendRate > gasRate)
    }
}
