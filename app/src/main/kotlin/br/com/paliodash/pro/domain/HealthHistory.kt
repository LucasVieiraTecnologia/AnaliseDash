package br.com.paliodash.pro.domain

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max

@Serializable
internal data class EventPoint(
    val offsetSeconds: Int, val temperature: Double?, val rpm: Double?, val voltage: Double?,
    val voltageSource: String?,
)

@Serializable
internal data class HealthEvent(val reason: String, val level: HealthLevel, val second: Long, val context: List<EventPoint>)

@Serializable
internal data class ComparisonReading(val value: Double, val temperature: Double, val source: String)

@Serializable
internal data class HealthComparison(
    val fuel: String, val coldCharge: ComparisonReading?, val hotIdleMap: ComparisonReading?,
)

internal class HealthHistory {
    private data class Point(val at: Long, val health: VehicleHealth)
    private data class Event(val at: Long, val health: VehicleHealth, val samples: MutableList<Point>)
    private val recent = ArrayDeque<Point>()
    private val events = mutableListOf<Event>()
    val eventCount get() = events.size
    private var key: String? = null
    private var firstAt: Long? = null
    private var lastSampleAt = -1_000L
    private var coldAt: Long? = null
    private var coldTemp = 0.0
    private var coldFinished = false
    private var chargeSince: Long? = null
    private var source: String? = null
    private var lastChargeAt: Long? = null
    private var coldCharge: ComparisonReading? = null

    fun collect(now: Long, health: VehicleHealth, data: Telemetry, driving: DrivingContext) {
        val first = firstAt ?: now.also { firstAt = it }
        if (now - lastSampleAt >= 1_000) {
            lastSampleAt = now
            val point = Point(now, health)
            recent.addLast(point)
            while (recent.firstOrNull()?.let { now - it.at > 10_000 } == true) recent.removeFirst()
            events.lastOrNull()?.takeIf { now - it.at in 1..10_000 }?.samples?.add(point)
        }
        if (health.alertKey != key && health.alertKey != null && health.alertKey != "history" && events.size < 24) {
            events.add(Event(now.coerceAtLeast(first), health, recent.toMutableList()))
        }
        key = health.alertKey
        if (coldFinished) return
        val temperature = health.temperature?.value
        if (coldAt == null && driving.phase == EnginePhase.STARTED &&
            (driving.runtimeSeconds ?: Long.MAX_VALUE) <= 8 && temperature != null && temperature < 50) {
            coldAt = now - (driving.runtimeSeconds ?: 0) * 1_000
            coldTemp = temperature
        }
        val start = coldAt ?: return
        if (now - start > 90_000 || health.rpm?.value == 0.0) {
            coldFinished = true
            return
        }
        val signal = if (data.freshValue(Signal.ECU_VOLTAGE, now) != null) Signal.ECU_VOLTAGE else Signal.ADAPTER_VOLTAGE
        val observation = data.readings[signal]?.observedAtMs
        val voltage = health.voltage?.takeIf { observation != null && now - observation <= 5_000 }
        if (voltage == null || voltage.value !in 13.0..14.8 || source != voltage.source) {
            chargeSince = null
            lastChargeAt = null
        }
        source = voltage?.source
        if (voltage != null && voltage.value in 13.0..14.8 && observation != null) {
            if (observation < start || observation == lastChargeAt) return
            if (lastChargeAt?.let { observation - it > 5_500 } == true) chargeSince = null
            lastChargeAt = observation
            val stable = chargeSince ?: observation.also { chargeSince = it }
            if (observation - stable >= 5_000) {
                coldCharge = ComparisonReading((stable - start) / 1_000.0, coldTemp, voltage.source)
                coldFinished = true
            }
        }
    }

    fun events(): List<HealthEvent> = events.map { event ->
        val start = firstAt ?: event.at
        HealthEvent(event.health.reason, event.health.level, (event.at - start) / 1_000,
            event.samples.map { point ->
                val health = point.health
                EventPoint(((point.at - event.at) / 1_000).toInt(), health.temperature?.value,
                    health.rpm?.value, health.voltage?.value, health.voltage?.source)
            })
    }

    fun comparison(fuel: String, map: SampleRange?, temperature: SampleRange?): HealthComparison =
        HealthComparison(fuel, coldCharge, if (map != null && map.readings >= 8 && temperature != null)
            ComparisonReading(map.average, temperature.average, "ECU (MAP)") else null)
}

internal fun historyNotice(history: List<HealthComparison>, fuel: String): String? {
    val comparable = history.filter { it.fuel == fuel }
    fun increased(metric: (HealthComparison) -> ComparisonReading?, delta: Double): Boolean {
        val measurements = comparable.mapNotNull(metric)
        val latest = measurements.firstOrNull() ?: return false
        val matched = measurements.filter { it.source == latest.source && abs(it.temperature - latest.temperature) <= 5 }
        if (matched.size < 8) return false
        val baseline = matched.drop(3).map { it.value }.sorted()
        val median = baseline[baseline.size / 2]
        return matched.take(3).all { it.value - median >= max(delta, median * 0.20) }
    }
    return when {
        increased(HealthComparison::coldCharge, 5.0) -> "A tensão demorou mais para estabilizar nas últimas três partidas frias comparáveis"
        increased(HealthComparison::hotIdleMap, 5.0) -> "O MAP em marcha lenta quente subiu nas últimas três viagens comparáveis"
        else -> null
    }
}
