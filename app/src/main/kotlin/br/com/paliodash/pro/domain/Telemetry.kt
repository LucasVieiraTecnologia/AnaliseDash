package br.com.paliodash.pro.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class Signal(val pid: Int?, val bytes: Int, val intervalMs: Long) {
    MIL(0x01, 4, 30_000),
    ECT(0x05, 1, 2_000),
    RPM(0x0C, 2, 1_100),
    SPEED(0x0D, 1, 1_400),
    MAP(0x0B, 1, 2_300),
    ADAPTER_VOLTAGE(null, 0, 3_500),
    ECU_VOLTAGE(0x42, 2, 4_500),
    LOAD(0x04, 1, 3_000),
    TPS(0x11, 1, 2_850),
    IAT(0x0F, 1, 4_500),
    ADVANCE(0x0E, 1, 4_900),
    STFT(0x06, 1, 6_000),
    LTFT(0x07, 1, 7_000),
    RUNTIME(0x1F, 2, 3_000),
    FUEL_LEVEL(0x2F, 1, 12_000),
    BAROMETER(0x33, 1, 15_000),
    MAF(0x10, 2, 6_000),
    AMBIENT(0x46, 1, 15_000),
    OIL_TEMP(0x5C, 1, 7_500),
    FUEL_RATE(0x5E, 2, 8_000),
    ENGINE_TORQUE(0x62, 1, 8_000),
    LAMBDA_B1S1(0x14, 2, 3_000),
    FUEL_LOOP(0x03, 2, 3_000);

    val maxAgeMs = maxOf(6_000L, intervalMs * 3)
}

data class Reading(val value: Double, val observedAtMs: Long)

data class SimulatedConsumption(val litersPerHour: Double, val kilometersPerLiter: Double?)

data class Telemetry(
    val readings: Map<Signal, Reading> = emptyMap(),
    val simulatedConsumption: SimulatedConsumption? = null,
) {
    fun freshValue(signal: Signal, nowMs: Long): Double? =
        readings[signal]?.takeIf { nowMs - it.observedAtMs in 0..signal.maxAgeMs }?.value
}

internal data class DiagnosticSnapshot(
    val advertisedPids: Set<Int> = emptySet(),
    val rawPids: Map<Int, String> = emptyMap(),
    val supportedPids: Set<Int> = advertisedPids,
)

enum class BluetoothKind(val label: String) { BLE("BLE"), SPP("Bluetooth Clássico (SPP)") }

enum class Stage { IDLE, CONNECTING, NEGOTIATING, LIVE, RETRY, SIMULATION, ERROR }

data class MonitorState(
    val stage: Stage = Stage.IDLE,
    val transport: BluetoothKind? = null,
    val protocol: String? = null,
    val detail: String? = null,
    val retryAtMs: Long? = null,
    val activeCodes: Set<String>? = null,
    val telemetry: Telemetry = Telemetry(),
) {
    val realSessionActive: Boolean
        get() = when (stage) {
            Stage.CONNECTING, Stage.NEGOTIATING, Stage.LIVE, Stage.RETRY -> true
            else -> false
        }
}

internal const val ELM_TRACE_LIMIT = 120

/** Session changes and write operations are confined to the Android main dispatcher. */
class TelemetryRepository {
    private var generation = 0L
    private val mutableState = MutableStateFlow(MonitorState())
    val state = mutableState.asStateFlow()

    fun begin(initial: MonitorState): Long {
        generation++
        resetContext()
        mutableElmTrace.value = emptyList()
        mutableState.value = initial
        return generation
    }

    fun publish(session: Long, update: MonitorState) {
        if (session != generation) return
        if (update.stage != Stage.LIVE && update.stage != Stage.SIMULATION) resetContext()
        mutableState.value = update
    }

    fun publishTelemetry(session: Long, update: Telemetry) {
        if (session == generation) mutableState.value = mutableState.value.copy(telemetry = update)
    }

    internal val diagnostic = MutableStateFlow(DiagnosticSnapshot())
    internal val driving = MutableStateFlow(DrivingContext())
    private val mutableElmTrace = MutableStateFlow<List<String>>(emptyList())
    internal val elmTrace = mutableElmTrace.asStateFlow()
    private var drivingTracker = DrivingTracker()

    internal fun appendTrace(session: Long, entry: String) {
        if (session != generation) return
        val current = mutableElmTrace.value
        mutableElmTrace.value = (current + entry).takeLast(ELM_TRACE_LIMIT)
    }

    internal fun publishDiagnostics(session: Long, snapshot: DiagnosticSnapshot) {
        if (session == generation) diagnostic.value = snapshot
    }

    internal fun updateDriving(session: Long, telemetry: Telemetry, now: Long) {
        if (session == generation) driving.value = drivingTracker.update(telemetry, now)
    }

    private fun resetContext() {
        diagnostic.value = DiagnosticSnapshot()
        driving.value = DrivingContext()
        drivingTracker = DrivingTracker()
    }

    fun publishCodes(session: Long, codes: Set<String>?) {
        if (session == generation) mutableState.value = mutableState.value.copy(activeCodes = codes)
    }

    fun end(session: Long) {
        if (session == generation) begin(MonitorState())
    }
}

data class AdapterTarget(
    val label: String,
    val bleAddress: String? = null,
    val classicAddress: String? = null,
) {
    init {
        require(bleAddress != null || classicAddress != null)
    }
}
