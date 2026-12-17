package br.com.paliodash.pro.domain

import kotlin.math.abs
import kotlinx.serialization.Serializable

@Serializable
internal data class SampleRange(val min: Double, val average: Double, val max: Double, val readings: Int)

@Serializable
internal data class TripSummary(
    val seconds: Long,
    val km: Double,
    val liters: Double,
    val kmPerLiter: Double? = null,
    val cost: Double,
    val ranges: Map<String, SampleRange>,
    val hotIdleMap: SampleRange? = null,
    val lambdaCrossingsPerMinuteObserved: Double? = null,
    val lambdaObservedSeconds: Long = 0,
    val confirmedDtcs: List<String>? = null,
    val pendingDtcs: List<String>? = null,
    val freezeFrame: Map<String, Double>? = null,
    val events: List<String>,
    val healthEvents: List<HealthEvent> = emptyList(),
    val comparison: HealthComparison? = null,
    val hotIdleTemperature: SampleRange? = null,
)

internal data class ObdEvidence(
    val confirmed: Set<String>? = null,
    val pending: Set<String>? = null,
    val freezeFrame: Map<String, Double>? = null,
    val requestId: Long? = null,
    val confirmedAtMs: Long? = null,
    val pendingAtMs: Long? = null,
    val readiness: String? = null,
)

internal data class AggregateInput(val now: Long, val data: Telemetry, val driving: DrivingContext, val evidence: ObdEvidence)

internal class TripAggregator {
    private class Bucket {
        private var first = true
        private var min = 0.0
        private var max = 0.0
        private var sum = 0.0
        private var size = 0
        fun add(x: Double) {
            min = if (first) x else minOf(min, x)
            max = if (first) x else maxOf(max, x)
            first = false
            sum += x
            size++
        }
        fun range() = if (size == 0) null else SampleRange(min.short(), (sum / size).short(), max.short(), size)
    }

    private val signals = linkedMapOf(
        Signal.RPM to "rpm", Signal.SPEED to "kmh", Signal.ECT to "ect_c", Signal.STFT to "stft_pct",
        Signal.LTFT to "ltft_pct", Signal.MAP to "map_kpa", Signal.TPS to "tps_pct",
        Signal.ECU_VOLTAGE to "ecu_v", Signal.ADVANCE to "avanco_graus", Signal.LAMBDA_B1S1 to "lambda_v", Signal.ADAPTER_VOLTAGE to "atrv_v",
    )
    private val buckets = signals.keys.associateWith { Bucket() }
    private val lastAt = mutableMapOf<Signal, Long>()
    private val hotIdle = Bucket()
    private val hotIdleTemperature = Bucket()
    private val flags = linkedSetOf<String>()
    private var confirmed: Set<String>? = null
    private var pending: Set<String>? = null
    private var freeze: Map<String, Double>? = null
    private var previousLambda: Reading? = null
    private var lambdaSecondsMs = 0L
    private var crossings = 0
    private var flatSince: Long? = null
    private var flatCount = 0
    private var flatAnchor: Double? = null
    private var idleRpm: Double? = null
    private var lowSince: Long? = null
    private var highTrimSince: Long? = null

    fun ingest(input: AggregateInput) {
        val (now, data, driving, evidence) = input
        val rpm = data.freshValue(Signal.RPM, now)
        val ect = data.freshValue(Signal.ECT, now)
        val speed = data.freshValue(Signal.SPEED, now)
        val hotIdleNow = ect != null && ect in 80.0..<100.0 && speed == 0.0 && rpm != null && rpm in 700.0..1_000.0
        val closedLoop = data.freshValue(Signal.FUEL_LOOP, now) == 2.0
        for ((signal, bucket) in buckets) {
            val sample = data.readings[signal] ?: continue
            val value = data.freshValue(signal, now) ?: continue
            if (lastAt[signal] == sample.observedAtMs) continue
            lastAt[signal] = sample.observedAtMs
            bucket.add(value)
            if (signal == Signal.MAP && hotIdleNow) {
                hotIdle.add(value)
                hotIdleTemperature.add(ect)
            }
            if (signal == Signal.LAMBDA_B1S1 && closedLoop && ect != null && ect >= 75 && rpm != null && rpm > 400) {
                ingestLambda(sample)
            }
        }
        if (!closedLoop || data.freshValue(Signal.LAMBDA_B1S1, now) == null) {
            previousLambda = null
            flatSince = null
        }
        if (driving.phase == EnginePhase.STARTED && ect != null && ect < 60) flags.add("cold_start_detected")
        val oldIdle = idleRpm
        if (speed == 0.0 && ect != null && ect >= 80 && oldIdle != null && rpm != null && rpm in 401.0..650.0 &&
            oldIdle - rpm >= 150) flags.add("idle_rpm_drop_event")
        idleRpm = rpm?.takeIf { speed == 0.0 && it in 700.0..1_000.0 }
        val ltft = data.freshValue(Signal.LTFT, now)
        highTrimSince = if (closedLoop && hotIdleNow && ltft != null && abs(ltft) > 10) highTrimSince ?: now else null
        if (highTrimSince?.let { now - it >= 15_000 } == true) flags.add("high_ltft_warning")
        val volts = data.freshValue(Signal.ECU_VOLTAGE, now) ?: data.freshValue(Signal.ADAPTER_VOLTAGE, now)
        lowSince = if (rpm != null && rpm > 400 && volts != null && volts < 12.2) lowSince ?: now else null
        if (lowSince?.let { now - it >= 5_000 } == true) flags.add("low_battery_voltage")
        updateEvidence(evidence)
    }

    fun updateEvidence(evidence: ObdEvidence) {
        if (evidence.confirmed != null) confirmed = evidence.confirmed
        if (evidence.pending != null) {
            pending = evidence.pending
            if (evidence.pending.isNotEmpty()) flags.add("pending_dtc_found")
        }
        if (evidence.freezeFrame != null) freeze = evidence.freezeFrame
    }

    private fun ingestLambda(sample: Reading) {
        val before = previousLambda
        val dt = before?.let { sample.observedAtMs - it.observedAtMs }
        if (before != null && dt != null && dt in 1..5_000) {
            lambdaSecondsMs += dt
            if ((before.value < 0.45) != (sample.value < 0.45)) crossings++
        }
        val anchor = flatAnchor
        if (dt == null || dt !in 1..5_000 || anchor == null || abs(anchor - sample.value) > 0.05) {
            flatSince = sample.observedAtMs
            flatCount = 0
            flatAnchor = sample.value
        }
        flatCount++
        if (flatCount >= 8 && flatSince?.let { sample.observedAtMs - it >= 30_000 } == true) {
            flags.add("lambda_flatline_detected")
        }
        previousLambda = sample
    }

    fun summary(seconds: Long, total: TripTotals): TripSummary {
        val ranges = signals.mapNotNull { (signal, name) -> buckets.getValue(signal).range()?.let { name to it } }.toMap()
        val observed = if (lambdaSecondsMs >= 15_000) (crossings * 60_000.0 / lambdaSecondsMs).short() else null
        return TripSummary(seconds, total.km.short(), total.liters.short(), total.average?.short(), total.cost.short(),
            ranges, hotIdle.range(), observed, lambdaSecondsMs / 1_000, confirmed?.sorted()?.take(20),
            pending?.sorted()?.take(20), freeze, flags.toList(), hotIdleTemperature = hotIdleTemperature.range())
    }
}

private fun Double.short() = kotlin.math.round(this * 100) / 100
