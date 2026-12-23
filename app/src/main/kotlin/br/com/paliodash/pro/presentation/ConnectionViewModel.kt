package br.com.paliodash.pro.presentation

import android.app.Application
import android.os.Build
import android.os.SystemClock
import br.com.paliodash.pro.domain.*
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import android.location.LocationManager
import br.com.paliodash.pro.domain.VehicleSelectionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import br.com.paliodash.pro.PalioDashApp
import br.com.paliodash.pro.data.bluetooth.AdapterCandidate
import br.com.paliodash.pro.domain.AdapterTarget
import br.com.paliodash.pro.service.ObdForegroundService
import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class AdapterDiscovery(
    val searching: Boolean = false,
    val ble: List<AdapterCandidate> = emptyList(),
    val classic: List<AdapterCandidate> = emptyList(),
    val message: String? = null,
)

class ConnectionViewModel(application: Application) : AndroidViewModel(application) {
    private val monitor = (application as PalioDashApp).monitor
    val state = monitor.telemetry.state
    internal val settings = monitor.settings
    val bluetooth = monitor.bluetooth
    internal val computer = monitor.computer
    internal val mirror = monitor.mirror
    internal val profiles = monitor.vehicle.profiles
    internal val selection = monitor.vehicle.state
    internal val isVehicleConfirmed get() = selection.value is VehicleSelectionState.Confirmed ||
        selection.value is VehicleSelectionState.AutoDetected
    internal val automaticSending = monitor.diagnosisQueue.automaticSending
    internal val keyConfigured = MutableStateFlow(false)
    internal val diagnosisBusy = MutableStateFlow(false)
    internal val diagnosisMessage = MutableStateFlow<String?>(null)

    private val mutableDiscovery = MutableStateFlow(AdapterDiscovery())
    val discovery = mutableDiscovery.asStateFlow()
    private val linkLog = MutableStateFlow(emptyList<LinkEvent>())
    internal val events = linkLog.asStateFlow()

    init {
        viewModelScope.launch {
            combine(state.map { it.stage }.distinctUntilChanged(),
                discovery.map { it.searching }.distinctUntilChanged(), mirror.link) { stage, scan, remote ->
                linkStep(stage, scan, remote)
            }.distinctUntilChanged().collect { step ->
                linkLog.update { it.record(step, System.currentTimeMillis()) }
            }
        }
        viewModelScope.launch { keyConfigured.value = withContext(Dispatchers.IO) { monitor.diagnosisQueue.keys.read() != null } }
    }

    suspend fun chooseVehicle(id: Int, replace: Boolean = false, bindVin: Boolean = true): Boolean =
        monitor.vehicle.confirm(id, replace, bindVin)

    internal fun setProtocolMode(mode: ObdProtocolMode) = monitor.setProtocolMode(mode)

    fun updateKey(key: String?) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { monitor.diagnosisQueue.keys.save(key) }
                keyConfigured.value = !key.isNullOrBlank()
                if (keyConfigured.value) monitor.diagnosisQueue.resume()
                diagnosisMessage.value = if (keyConfigured.value) "Chave salva. Controle os envios na aba Análise." else "Chave removida."
            } catch (_: IllegalArgumentException) {
                diagnosisMessage.value = "Informe uma chave pessoal da API Anthropic."
            } catch (_: java.security.GeneralSecurityException) {
                diagnosisMessage.value = "O Android não conseguiu salvar a chave no Keystore."
            } catch (_: java.security.ProviderException) {
                diagnosisMessage.value = "O Android não conseguiu salvar a chave no Keystore."
            } catch (_: IllegalStateException) {
                diagnosisMessage.value = "O Android não conseguiu salvar a chave."
            }
        }
    }

    fun diagnose(symptoms: List<String>) {
        if (diagnosisBusy.value) return
        diagnosisBusy.value = true
        viewModelScope.launch {
            try {
                diagnosisMessage.value = "Lendo códigos e preparando o resumo…"
                diagnosisMessage.value = computer.diagnoseNow(symptoms)
            } catch (_: android.database.sqlite.SQLiteException) {
                diagnosisMessage.value = "Não foi possível salvar o diagnóstico."
            } finally {
                diagnosisBusy.value = false
            }
        }
    }

    fun changeAutomatic(enabled: Boolean) {
        viewModelScope.launch { monitor.diagnosisQueue.setAutomatic(enabled) }
    }

    fun sendDiagnosis(id: String) {
        viewModelScope.launch {
            val hasKey = withContext(Dispatchers.IO) { monitor.diagnosisQueue.authorizedKey(manual = true) != null }
            if (!hasKey) {
                keyConfigured.value = false
                diagnosisMessage.value = "Configure sua chave da API antes de enviar."
                return@launch
            }
            computer.dao.retryDiagnosis(id)
            monitor.diagnosisQueue.enqueue(id, manual = true)
            diagnosisMessage.value = "Envio solicitado. A fila aguarda conexão quando necessário."
        }
    }
    internal val driving = monitor.telemetry.driving.asStateFlow()
    internal val diagnostics = monitor.telemetry.diagnostic.asStateFlow()
    internal val elmTrace = monitor.telemetry.elmTrace
    internal val watchedPid = monitor.requestedPid.asStateFlow()
    internal fun watchPid(pid: Int?) {
        monitor.requestedPid.value = pid
    }

    private var scanJob: Job? = null

    fun listPaired() {
        try {
            val paired = bluetooth.bondedClassic()
            mutableDiscovery.update {
                it.copy(classic = paired, message = if (paired.isEmpty()) "Nenhum dispositivo clássico pareado." else null)
            }
        } catch (failure: IOException) {
            report(failure.message ?: "Bluetooth indisponível.")
        } catch (failure: SecurityException) {
            report(failure.message ?: "Permissão de Bluetooth negada.")
        }
    }

    fun scanBle() {
        if (scanJob?.isActive == true) return
        if (Build.VERSION.SDK_INT < 31) {
            val manager = getApplication<Application>().getSystemService(LocationManager::class.java)
            if (manager == null || !LocationManagerCompat.isLocationEnabled(manager)) {
                report("Neste Android, ative a localização do sistema para buscar Bluetooth LE.")
                return
            }
        }
        scanJob = viewModelScope.launch {
            mutableDiscovery.update { it.copy(searching = true, ble = emptyList(), message = null) }
            val seen = mutableMapOf<String, AdapterCandidate>()
            var lastRefresh = -500L
            fun refresh() {
                lastRefresh = android.os.SystemClock.elapsedRealtime()
                val sorted = seen.values.sortedWith(
                    compareByDescending<AdapterCandidate> { it.looksLikeObd }.thenByDescending { it.rssi })
                mutableDiscovery.update { it.copy(ble = sorted) }
            }
            try {
                withTimeoutOrNull(9_000) {
                    bluetooth.scanBle().collect { candidate ->
                        val previous = seen[candidate.address]
                        seen[candidate.address] = if (previous == null) candidate else candidate.copy(
                            name = if (candidate.name == "BLE sem nome") previous.name else candidate.name,
                            looksLikeObd = candidate.looksLikeObd || previous.looksLikeObd,
                        )
                        if (android.os.SystemClock.elapsedRealtime() - lastRefresh >= 400L) refresh()
                    }
                }
                refresh()
                if (seen.isEmpty()) report("Nenhum BLE encontrado. Confira se o adaptador está energizado.")
            } catch (failure: IOException) {
                report(failure.message ?: "A busca BLE falhou.")
            } catch (failure: SecurityException) {
                report(failure.message ?: "Permissão de Bluetooth negada.")
            } catch (failure: IllegalStateException) {
                report(failure.message ?: "O Android interrompeu a busca BLE.")
            } finally {
                mutableDiscovery.update { it.copy(searching = false) }
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
    }

    fun selectBle(candidate: AdapterCandidate) {
        monitor.setTarget(AdapterTarget(candidate.name, bleAddress = candidate.address))
        report(null)
    }

    fun selectClassic(candidate: AdapterCandidate) {
        monitor.setTarget(AdapterTarget(candidate.name, classicAddress = candidate.address))
        report(null)
    }

    fun resetSelection() {
        monitor.setTarget(null)
        report(null)
    }

    fun connect() {
        viewModelScope.launch {
            scanJob?.cancelAndJoin()
            if (settings.value.simulation || state.value.realSessionActive || mirror.remote.value != null) return@launch
            val target = settings.value.target ?: return@launch
            try {
                ObdForegroundService.start(getApplication<Application>(), target)
                report(null)
            } catch (failure: RuntimeException) {
                report(failure.message ?: "O Android recusou iniciar a conexão.")
            }
        }
    }

    fun disconnect() = ObdForegroundService.stop(getApplication<Application>())

    fun receiveMirror(ip: String, key: String) {
        if (state.value.realSessionActive || !mirror.startReceiving(ip, key)) return
        stopScan()
        simulate(false)
    }

    fun connectMirrorAuto(code: String) {
        if (state.value.realSessionActive || !mirror.connectAutomatically(code)) return
        stopScan()
        simulate(false)
    }

    fun simulate(enabled: Boolean) {
        if (enabled) stopScan()
        monitor.setSimulation(enabled)
        report(null)
    }

    fun simulateOverheat(enabled: Boolean) = monitor.setSimulatedOverheat(enabled)
    fun simulateSignalLoss(enabled: Boolean) = monitor.setSimulatedSignalLoss(enabled)
    fun simulateDtc(enabled: Boolean) = monitor.setSimulatedDtc(enabled)

    fun report(message: String?) {
        mutableDiscovery.update { it.copy(message = message) }
    }
}
