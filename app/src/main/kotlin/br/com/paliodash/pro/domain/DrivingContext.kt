package br.com.paliodash.pro.domain

import kotlin.math.abs

internal enum class EnginePhase(val label: String) {
    UNKNOWN("Identificando regime"),
    OFF("Motor parado segundo a ECU"),
    CRANKING("Giro de partida"),
    STARTED("Ligou recentemente"),
    WARMING("Em aquecimento"),
    IDLE("Marcha lenta provável"),
    MOVING("Em rodagem"),
    STOPPED("Parado, motor ligado"),
}

internal enum class TemperatureTrend { RISING, STABLE, FALLING, LEARNING }

internal data class DrivingContext(
    val phase: EnginePhase = EnginePhase.UNKNOWN,
    val runtimeSeconds: Long? = null,
    val runtimeFromEcu: Boolean = false,
    val temperatureTrend: TemperatureTrend = TemperatureTrend.LEARNING,
    val lowChargingSeconds: Long? = null,
    val accelerating: Boolean = false,
)

/** Keeps only recent measurements from the current link. Reconnection alone is never a start event. */
internal class DrivingTracker {
    private var stoppedAt: Long? = null
    private var observedStartAt: Long? = null
    private var lowVoltageAt: Long? = null
    private var lastTemperature: Long? = null
    private val temperatures = ArrayDeque<Reading>()
    private val speeds = ArrayDeque<Reading>()

    fun update(input: Telemetry, now: Long): DrivingContext {
        val rpm = input.freshValue(Signal.RPM, now)
        val rpmAt = input.readings[Signal.RPM]?.observedAtMs
        if (rpm != null && rpmAt != null && rpm < 400) {
            stoppedAt = rpmAt
            observedStartAt = null
        } else if (rpm != null && rpmAt != null && observedStartAt == null) {
            if (stoppedAt?.let { rpmAt - it in 1..12_000 } == true) observedStartAt = rpmAt
            stoppedAt = null
        }
        val running = rpm != null && rpm >= 400
        val ecuSeconds = input.freshValue(Signal.RUNTIME, now)?.toLong()?.takeIf {
            running && (observedStartAt?.let { start ->
                (input.readings[Signal.RUNTIME]?.observedAtMs ?: Long.MIN_VALUE) >= start
            } ?: true)
        }
        val runtime = ecuSeconds ?: observedStartAt?.takeIf { running }?.let { (now - it) / 1_000 }
        val speed = input.freshValue(Signal.SPEED, now)
        val moving = speed != null && speed > 0
        input.readings[Signal.SPEED]?.takeIf { speed != null }?.let {
            if (speeds.lastOrNull()?.observedAtMs != it.observedAtMs) speeds.addLast(it)
        }
        while (speeds.firstOrNull()?.let { now - it.observedAtMs > 5_000 } == true) speeds.removeFirst()
        val accelerating = moving && speeds.size >= 2 && speeds.last().value - speeds.first().value >= 5
        val ect = input.freshValue(Signal.ECT, now)
        val temperature = input.readings[Signal.ECT]
        if (ect != null && temperature != null && temperature.observedAtMs != lastTemperature) {
            temperatures.addLast(temperature)
            lastTemperature = temperature.observedAtMs
        }
        while (temperatures.firstOrNull()?.let { now - it.observedAtMs > 40_000 } == true) temperatures.removeFirst()
        val trend = temperatureTrend(now)
        val voltage = input.freshValue(Signal.ECU_VOLTAGE, now) ?: input.freshValue(Signal.ADAPTER_VOLTAGE, now)
        val low = running && voltage != null && voltage < 13.0
        lowVoltageAt = if (low) lowVoltageAt ?: now else null
        val phase = when {
            rpm == null -> EnginePhase.UNKNOWN
            rpm == 0.0 -> EnginePhase.OFF
            !running -> EnginePhase.CRANKING
            runtime != null && runtime <= 60 -> EnginePhase.STARTED
            moving -> EnginePhase.MOVING
            ect != null && ect < 80 -> EnginePhase.WARMING
            speed == 0.0 && rpm in 700.0..950.0 -> EnginePhase.IDLE
            speed == 0.0 -> EnginePhase.STOPPED
            else -> EnginePhase.UNKNOWN
        }
        return DrivingContext(phase, runtime, ecuSeconds != null, trend, lowVoltageAt?.let { (now - it) / 1_000 }, accelerating)
    }

    private fun temperatureTrend(now: Long): TemperatureTrend {
        val first = temperatures.firstOrNull() ?: return TemperatureTrend.LEARNING
        val latest = temperatures.last()
        if (now - latest.observedAtMs > Signal.ECT.maxAgeMs ||
            latest.observedAtMs - first.observedAtMs < 15_000) return TemperatureTrend.LEARNING
        val delta = latest.value - first.value
        return when {
            abs(delta) < 2 -> TemperatureTrend.STABLE
            delta > 0 -> TemperatureTrend.RISING
            else -> TemperatureTrend.FALLING
        }
    }
}
