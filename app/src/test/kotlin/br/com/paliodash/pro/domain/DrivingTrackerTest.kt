package br.com.paliodash.pro.domain

import org.junit.Assert.*
import org.junit.Test

class DrivingTrackerTest {
    @Test fun connectingWithEngineRunningDoesNotInventAPartida() {
        val tracker = DrivingTracker()
        val state = tracker.update(readings(0, Signal.RPM to 800.0, Signal.ECT to 90.0, Signal.SPEED to 0.0), 0)
        assertEquals(EnginePhase.IDLE, state.phase)
        assertNull(state.runtimeSeconds)
    }

    @Test fun observedRpmTransitionAndEcuCounterIdentifyRecentStarts() {
        val tracker = DrivingTracker()
        tracker.update(readings(0, Signal.RPM to 0.0), 0)
        val recent = tracker.update(readings(2000, Signal.RPM to 850.0, Signal.ECT to 43.0), 2000)
        assertEquals(EnginePhase.STARTED, recent.phase)
        assertEquals(0L, recent.runtimeSeconds)
        assertFalse(recent.runtimeFromEcu)
        val fromEcu = DrivingTracker().update(readings(9000, Signal.RPM to 850.0, Signal.RUNTIME to 4.0), 9000)
        assertEquals(EnginePhase.STARTED, fromEcu.phase)
        assertTrue(fromEcu.runtimeFromEcu)
        assertEquals(4L, fromEcu.runtimeSeconds)
    }

    @Test fun comparesDistinctTemperatureAndSpeedSamples() {
        val tracker = DrivingTracker()
        tracker.update(readings(0, Signal.RPM to 850.0, Signal.ECT to 45.0), 0)
        tracker.update(readings(12_000, Signal.RPM to 1500.0, Signal.ECT to 55.0, Signal.SPEED to 10.0), 12_000)
        val state = tracker.update(readings(16_000, Signal.RPM to 1800.0, Signal.ECT to 60.0, Signal.SPEED to 20.0), 16_000)
        assertEquals(TemperatureTrend.RISING, state.temperatureTrend)
        assertEquals(EnginePhase.MOVING, state.phase)
        assertTrue(state.accelerating)
    }

    private fun readings(at: Long, vararg values: Pair<Signal, Double>) =
        Telemetry(values.associate { (signal, value) -> signal to Reading(value, at) })
}
