package br.com.paliodash.pro

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.os.SystemClock
import br.com.paliodash.pro.data.ai.Anthropic
import br.com.paliodash.pro.data.ai.ApiKeyStore
import br.com.paliodash.pro.data.ai.DiagnosisQueue
import br.com.paliodash.pro.data.local.PalioDatabase
import br.com.paliodash.pro.data.vehicle.VehicleManager
import br.com.paliodash.pro.domain.ObdEvidence
import br.com.paliodash.pro.service.TripMonitor
import br.com.paliodash.pro.service.RadarMonitor
import br.com.paliodash.pro.data.mirror.HealthMirror
import br.com.paliodash.pro.data.mirror.WebCarState
import br.com.paliodash.pro.domain.instruments
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import br.com.paliodash.pro.data.bluetooth.BluetoothAccess
import br.com.paliodash.pro.data.bluetooth.ElmBluetoothConnector
import br.com.paliodash.pro.data.obd.LiveObd
import br.com.paliodash.pro.data.obd.Simulator
import br.com.paliodash.pro.domain.AdapterTarget
import br.com.paliodash.pro.domain.MonitorState
import br.com.paliodash.pro.domain.ObdProtocolMode
import br.com.paliodash.pro.domain.Stage
import br.com.paliodash.pro.domain.Signal
import br.com.paliodash.pro.domain.TelemetryRepository
import br.com.paliodash.pro.domain.forMirror
import br.com.paliodash.pro.service.ObdForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltAndroidApp
class PalioDashApp : Application() {
    @Inject internal lateinit var monitor: MonitorContainer
    private val radarScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val radarMirror: HealthMirror by lazy { HealthMirror(this, radarScope, radar = { radar.wifiSnapshot() }) }
    internal val radar: RadarMonitor by lazy { RadarMonitor(this, radarMirror) }
}

internal data class MonitorSettings(
    val target: AdapterTarget?,
    val simulation: Boolean,
    val simulatedOverheat: Boolean = false,
    val simulatedSignalLoss: Boolean = false,
    val simulatedDtc: Boolean = false,
    val protocolMode: ObdProtocolMode = ObdProtocolMode.AUTO,
)

@Singleton
internal class MonitorContainer @Inject constructor(@param:ApplicationContext private val context: Context) {
    val telemetry = TelemetryRepository()
    val bluetooth = BluetoothAccess(context)
    val requestedPid = MutableStateFlow<Int?>(null)
    val liveObd = LiveObd(ElmBluetoothConnector(context, bluetooth))

    private val preferences = context.getSharedPreferences("monitor_settings", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val database = PalioDatabase.open(context)
    val vehicle = VehicleManager(database.dao())
    val evidence = MutableStateFlow(ObdEvidence())
    val inspectionRequest = MutableStateFlow<Long?>(null)
    val diagnosisQueue = DiagnosisQueue(context, database.dao(), ApiKeyStore(context))
    val anthropic = Anthropic(context)
    val computer = TripMonitor(context, scope, telemetry, database.dao(), vehicle, evidence, inspectionRequest, diagnosisQueue)
    val mirror = HealthMirror(
        context = context,
        scope = scope,
        webState = {
            val sample = computer.state.value
            val stage = telemetry.state.value.stage
            val mirrored = sample.health.forMirror(stage, SystemClock.elapsedRealtime() - sample.refreshedAtMs, allowSimulation = true)
            val radarState = (context.applicationContext as? PalioDashApp)?.radar?.state?.value
            val data = mirrored.instruments(radarState?.gpsSpeedKmh)
            val approach = radarState?.approach
            WebCarState(
                speedKmh = data.speed,
                speedSource = if (data.gps) "GPS" else "ECU",
                rpm = data.rpm,
                coolantC = data.temperature,
                voltageV = data.voltage,
                instantKmL = mirrored.eco?.instant,
                hourlyLh = mirrored.eco?.hourly,
                averageKmL = mirrored.eco?.average,
                tripKm = mirrored.eco?.km,
                level = mirrored.level.name,
                levelLabel = mirrored.level.label,
                reason = mirrored.reason,
                simulation = mirrored.simulation,
                radarText = approach?.let {
                    val limit = it.point.limitKmh?.let { v -> " · Limite $v km/h" }.orEmpty()
                    "${it.point.type.label} · ${it.distanceMeters} m$limit"
                },
                radarOverLimit = approach?.overLimit == true,
            )
        },
        health = {
            val sample = computer.state.value
            val base = sample.health.forMirror(telemetry.state.value.stage, SystemClock.elapsedRealtime() - sample.refreshedAtMs, allowSimulation = true)
            val gpsKmh = (context.applicationContext as? PalioDashApp)?.radar?.state?.value?.gpsSpeedKmh
            if (base.obdAvailable == true && !base.simulation && base.speed == null && gpsKmh != null && gpsKmh >= 0) {
                base.copy(speed = br.com.paliodash.pro.domain.HealthReading(gpsKmh.toDouble(), 0, "GPS Galaxy"))
            } else {
                base
            }
        },
    )
    private val mutableSettings = MutableStateFlow(loadSettings())
    val settings = mutableSettings.asStateFlow()
    private var demoJob: Job? = null
    private var overheatingSinceMs: Long? = null

    init {
        if (settings.value.simulation) startSimulation()
        scope.launch { diagnosisQueue.resume() }
    }

    private fun loadSettings(): MonitorSettings {
        val ble = preferences.getString("ble_address", null)?.takeIf(BluetoothAdapter::checkBluetoothAddress)
        val classic = preferences.getString("classic_address", null)?.takeIf(BluetoothAdapter::checkBluetoothAddress)
        val target = if (ble != null || classic != null) {
            AdapterTarget(preferences.getString("adapter_label", null) ?: "Adaptador OBD", ble, classic)
        } else {
            null
        }
        val mode = ObdProtocolMode.fromName(preferences.getString("protocol_mode", null))
        return MonitorSettings(target, preferences.getBoolean("simulation", false), protocolMode = mode)
    }

    fun setProtocolMode(mode: ObdProtocolMode) {
        preferences.edit().putString("protocol_mode", mode.name).apply()
        mutableSettings.value = settings.value.copy(protocolMode = mode)
    }

    fun setTarget(target: AdapterTarget?) {
        preferences.edit()
            .putString("adapter_label", target?.label)
            .putString("ble_address", target?.bleAddress)
            .putString("classic_address", target?.classicAddress)
            .apply()
        mutableSettings.value = settings.value.copy(target = target)
    }

    fun setSimulation(enabled: Boolean) {
        if (settings.value.simulation == enabled) return
        preferences.edit().putBoolean("simulation", enabled).apply()
        mutableSettings.value = settings.value.copy(simulation = enabled, simulatedOverheat = false, simulatedSignalLoss = false, simulatedDtc = false)
        if (enabled) {
            if (mirror.receiving.value) mirror.stop()
            ObdForegroundService.stop(context)
            startSimulation()
        } else {
            demoJob?.cancel()
            demoJob = null
            overheatingSinceMs = null
            telemetry.begin(MonitorState())
        }
    }

    fun setSimulatedOverheat(enabled: Boolean) {
        if (!settings.value.simulation) return
        overheatingSinceMs = if (enabled) SystemClock.elapsedRealtime() else null
        mutableSettings.value = settings.value.copy(simulatedOverheat = enabled)
    }

    fun setSimulatedSignalLoss(enabled: Boolean) {
        if (settings.value.simulation) mutableSettings.value = settings.value.copy(simulatedSignalLoss = enabled)
    }

    fun setSimulatedDtc(enabled: Boolean) {
        if (settings.value.simulation) mutableSettings.value = settings.value.copy(simulatedDtc = enabled)
    }

    private fun startSimulation() {
        demoJob?.cancel()
        overheatingSinceMs = null
        val session = telemetry.begin(MonitorState(stage = Stage.SIMULATION))
        val simulator = Simulator(SystemClock.elapsedRealtime())
        demoJob = scope.launch {
            while (true) {
                val now = SystemClock.elapsedRealtime()
                val sample = simulator.sample(now, overheatingSinceMs)
                val demo = settings.value
                val reading = if (demo.simulatedSignalLoss) sample.copy(readings = sample.readings - Signal.ECT) else sample
                val codes = if (demo.simulatedDtc) setOf("P0300") else emptySet()
                evidence.value = ObdEvidence(confirmed = codes, pending = emptySet(),
                    confirmedAtMs = now, pendingAtMs = now)
                telemetry.publishCodes(session, codes)
                telemetry.updateDriving(session, reading, now)
                telemetry.publishTelemetry(session, reading)
                delay(500)
            }
        }
    }
}
