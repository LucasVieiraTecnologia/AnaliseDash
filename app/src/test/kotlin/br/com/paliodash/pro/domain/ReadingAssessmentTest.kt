package br.com.paliodash.pro.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingAssessmentTest {
    @Test fun coolantUsesAllThreeBandsAndDropsStaleData() {
        val signal = Signal.ECT
        assertEquals(ReadingLevel.CONTEXT, snapshot(signal to 35.0).assess(signal, 10).level)
        assertEquals(ReadingLevel.OK, snapshot(signal to 99.0).assess(signal, 10).level)
        assertEquals(ReadingLevel.CAUTION, snapshot(signal to 100.0).assess(signal, 10).level)
        assertEquals(ReadingLevel.CHECK, snapshot(signal to 105.0).assess(signal, 10).level)
        assertEquals(ReadingLevel.MISSING, snapshot(signal to 90.0).assess(signal, 60_000).level)
    }

    @Test fun chargingAndIdleDependOnOperatingContext() {
        val volts = Signal.ECU_VOLTAGE
        assertEquals(ReadingLevel.CONTEXT, snapshot(volts to 12.1, Signal.RPM to 0.0).assess(volts, 10).level)
        assertEquals(ReadingLevel.CHECK, snapshot(volts to 12.1, Signal.RPM to 800.0).assess(volts, 10).level)
        assertEquals(ReadingLevel.OK, snapshot(volts to 13.7, Signal.RPM to 800.0).assess(volts, 10).level)
        val moving = snapshot(Signal.RPM to 2750.0, Signal.ECT to 90.0, Signal.SPEED to 60.0, Signal.MAP to 80.0)
        assertEquals(ReadingLevel.CONTEXT, moving.assess(Signal.RPM, 10).level)
        assertEquals(ReadingLevel.CONTEXT, moving.assess(Signal.MAP, 10).level)
    }

    private fun snapshot(vararg data: Pair<Signal, Double>) =
        Telemetry(data.associate { (signal, value) -> signal to Reading(value, 10) })
}
