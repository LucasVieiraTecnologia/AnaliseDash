package br.com.paliodash.pro.data.obd

import br.com.paliodash.pro.domain.Reading
import br.com.paliodash.pro.domain.Signal
import br.com.paliodash.pro.domain.SimulatedConsumption
import br.com.paliodash.pro.domain.Telemetry
import kotlin.math.PI
import kotlin.math.sin

class Simulator(private val startedAtMs: Long) {
    fun sample(nowMs: Long, overheatingSinceMs: Long?): Telemetry {
        val elapsed = (nowMs - startedAtMs).coerceAtLeast(0) / 1_000.0
        val phase = elapsed % 60
        val speed = when {
            phase < 5 -> 0.0
            phase < 13 -> (phase - 5) * 6.5
            phase < 46 -> 52 + sin((phase - 13) / 33 * 2 * PI) * 13
            phase < 56 -> (56 - phase) * 5.2
            else -> 0.0
        }
        val rpm = if (speed < 0.5) 860 + sin(elapsed * 4) * 45 else 1_150 + speed * 29 + sin(elapsed * 2) * 170
        val normalTemperature = minOf(89.0 + sin(elapsed / 11) * 1.6, 27 + elapsed * 0.85)
        val heatElapsed = overheatingSinceMs?.let { (nowMs - it).coerceAtLeast(0) / 1_000.0 }
        val temperature = heatElapsed?.let { (97 + it * 1.6).coerceAtMost(111.0) } ?: normalTemperature
        val litersPerHour = if (speed < 0.5) 0.75 + sin(elapsed) * 0.08 else 1.05 + speed / 15.5 + sin(elapsed) * 0.35
        val measurements = mapOf(
            Signal.RUNTIME to elapsed,
            Signal.FUEL_LEVEL to 42.0,
            Signal.BAROMETER to 91.0,
            Signal.ECT to temperature,
            Signal.RPM to rpm,
            Signal.SPEED to speed,
            Signal.MAP to (32 + speed * 0.68 + sin(elapsed) * 4),
            Signal.ADAPTER_VOLTAGE to (13.95 + sin(elapsed / 4) * 0.16),
            Signal.ECU_VOLTAGE to (13.83 + sin(elapsed / 4) * 0.16),
            Signal.LOAD to (20 + speed * 0.55),
            Signal.TPS to (9 + speed * 0.42),
            Signal.IAT to (28 + elapsed.coerceAtMost(90.0) * 0.11),
            Signal.ADVANCE to (12 + speed * 0.25),
            Signal.STFT to (sin(elapsed / 3) * 4.2),
            Signal.LTFT to (2 + sin(elapsed / 12) * 1.6),
        ).mapValues { (_, value) -> Reading(value, nowMs) }
        return Telemetry(
            readings = measurements,
            simulatedConsumption = SimulatedConsumption(litersPerHour, speed.takeIf { it >= 1 }?.div(litersPerHour)),
        )
    }
}
