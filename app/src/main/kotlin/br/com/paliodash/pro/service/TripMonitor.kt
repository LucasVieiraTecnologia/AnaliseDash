package br.com.paliodash.pro.service

import android.content.Context
import android.database.sqlite.SQLiteException
import android.media.AudioAttributes
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import br.com.paliodash.pro.data.ai.*
import br.com.paliodash.pro.data.local.*
import br.com.paliodash.pro.data.vehicle.VehicleManager
import br.com.paliodash.pro.domain.*
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal data class ComputerState(
    val sample: TripSample = TripSample(null, null),
    val totals: TripTotals = TripTotals(),
    val heat: Heat = Heat.NORMAL,
    val alert: String? = null,
    val health: VehicleHealth = VehicleHealth(),
    val refreshedAtMs: Long = 0,
)

private class ActiveTrip(val vehicleId: Int, val startedAt: Long, val startMono: Long) {
    val id: String = UUID.randomUUID().toString()
    val aggregator = TripAggregator()
    var healthHistory = HealthHistory()
    var saved: TripTotals? = null
    var savedEvents = 0
    var persistedAt = startMono
    var lastRunningAt = startMono
    var stoppedSince: Long? = null
}

@OptIn(ExperimentalCoroutinesApi::class)
internal class TripMonitor(
    context: Context, private val scope: CoroutineScope, private val repository: TelemetryRepository,
    val dao: PalioDao, private val vehicle: VehicleManager, private val evidence: StateFlow<ObdEvidence>,
    private val inspectionRequest: MutableStateFlow<Long?>, private val queue: DiagnosisQueue,
) {
    private val appContext = context.applicationContext

    fun defaultsFor(vehicleId: Int) = FuelRow(id = vehicleId, fuel = Fuel.GASOLINE.name, ethanolPercent = 30.0,
        efficiency = 0.80, price = 0.0, startingOdometer = 0.0, voice = true)

    val selectedId = vehicle.profiles.map { rows -> rows.firstOrNull { it.isLastSelected }?.id ?: 1 }
        .distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, 1)
    val settings = selectedId.flatMapLatest { id -> dao.settings(id).map { it ?: defaultsFor(id) } }
        .stateIn(scope, SharingStarted.Eagerly, defaultsFor(1))
    val trips = selectedId.flatMapLatest { dao.trips(it) }
    val maintenance = selectedId.flatMapLatest { dao.maintenance(it) }
    val distance = selectedId.flatMapLatest { dao.distance(it) }
    private val comparisons = selectedId.flatMapLatest { id ->
        dao.trips(id).map { rows ->
            id to rows.mapNotNull { row -> row.summaryJson?.let { raw ->
                runCatching { diagnosticJson.decodeFromString(TripSummary.serializer(), raw).comparison }.getOrNull()
            } }
        }.flowOn(Dispatchers.Default)
    }.stateIn(scope, SharingStarted.Eagerly, 0 to emptyList())
    val diagnoses = selectedId.flatMapLatest { dao.diagnoses(it) }
    private val computer = MutableStateFlow(ComputerState())
    val state = computer.asStateFlow()
    private val history = ArrayDeque<AggregateInput>()
    private var historyVehicleId: Int? = null
    private val pendingVoice = ArrayDeque<String>()
    private var voice: TextToSpeech? = null
    private var voiceReady = false
    private var voiceFailed = false

    init {
        scope.launch { monitor() }
    }

    private fun ensureVoice() {
        if (voice != null) return
        voice = TextToSpeech(appContext) { status ->
            scope.launch {
                yield()
                voiceReady = status == TextToSpeech.SUCCESS &&
                    (voice?.setLanguage(Locale.forLanguageTag("pt-BR")) ?: -1) >= 0
                voiceFailed = !voiceReady
                if (voiceReady) {
                    voice?.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    if (settings.value.voice) pendingVoice.forEach(::speak)
                }
                pendingVoice.clear()
            }
        }
    }

    private fun speak(text: String) {
        if (!settings.value.voice || voiceFailed) return
        if (!voiceReady) {
            ensureVoice()
            if (pendingVoice.size < 8) pendingVoice.addLast(text)
            return
        }
        voice?.speak(text, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
    }

    private fun confirmedVehicle(): Int? = when (val identity = vehicle.state.value) {
        is VehicleSelectionState.AutoDetected -> identity.vehicleId
        is VehicleSelectionState.Confirmed -> identity.vehicleId
        else -> null
    }

    private suspend fun profileFuel(id: Int): FuelRow =
        settings.value.takeIf { it.id == id } ?: dao.readFuel(id) ?: defaultsFor(id)

    private fun setup(id: Int?, config: FuelRow): FuelSetup? {
        val model = FactoryVehicle.byId(id) ?: return null
        return FuelSetup(Fuel.fromName(config.fuel), config.ethanolPercent, config.efficiency, config.price, model.displacementCc)
    }

    private fun diagnosis(id: String, tripId: String, model: FactoryVehicle, fuel: String, summary: TripSummary,
        symptoms: List<String>, source: String): DiagnosisRow {
        val fuelLabel = when (fuel) {
            "ETHANOL" -> "ETANOL"
            "BLEND" -> "MISTO"
            "VARIABLE" -> "VARIOU_NA_VIAGEM"
            else -> "GASOLINA"
        }
        val input = DiagnosisInput(model.title, fuelLabel, symptoms.take(6), source, summary)
        return DiagnosisRow(id, tripId, model.id, System.currentTimeMillis(), "PENDING_ANALYSIS",
            diagnosticJson.encodeToString(DiagnosisInput.serializer(), input))
    }

    suspend fun diagnoseNow(symptoms: List<String>): String {
        val id = confirmedVehicle() ?: return "Confirme o veículo antes de diagnosticar."
        val model = FactoryVehicle.byId(id) ?: return "Perfil indisponível."
        if (repository.state.value.stage != Stage.LIVE) return "Conecte o scanner para diagnosticar."
        if (historyVehicleId != id || history.isEmpty()) return "Aguarde as primeiras leituras deste veículo."
        val snapshot = history.toList()
        val request = SystemClock.elapsedRealtime()
        inspectionRequest.value = request
        try {
            val measured = withTimeoutOrNull(30_000) {
                evidence.first { it.requestId == request }
            }
            if (confirmedVehicle() != id) return "O perfil mudou. Confirme o veículo e repita."
            val config = profileFuel(id)
            val setup = setup(id, config) ?: return "Não foi possível preparar o diagnóstico."
            val (trip, requestRow) = withContext(Dispatchers.Default) {
                val aggregate = TripAggregator()
                var totals = TripTotals()
                var previous: Pair<TripSample, Long>? = null
                for (entry in snapshot) {
                    aggregate.ingest(entry)
                    val sample = entry.data.tripSample(entry.now, setup)
                    previous?.let { (last, at) -> totals = totals.integrate(last, sample, entry.now - at, config.price) }
                    previous = sample to entry.now
                }
                if (measured != null) aggregate.updateEvidence(measured)
                val duration = (snapshot.last().now - snapshot.first().now) / 1_000
                val summary = aggregate.summary(duration, totals)
                val tripId = UUID.randomUUID().toString()
                val now = System.currentTimeMillis()
                val builtTrip = TripRow(tripId, now - duration * 1_000, now, summary.km, summary.liters, summary.kmPerLiter,
                    summary.cost, id, manualSnapshot = true, summaryJson = diagnosticJson.encodeToString(TripSummary.serializer(), summary))
                val builtRequest = diagnosis(tripId, tripId, model, config.fuel, summary, symptoms, "snapshot manual")
                builtTrip to builtRequest
            }
            dao.finishTrip(trip, requestRow)
            queue.enqueue(requestRow.id)
            return if (measured == null || (measured.confirmed == null && measured.pending == null))
                "Resumo salvo. A leitura imediata de códigos ficou indisponível."
            else "Resumo salvo. Envie pela aba Análise ou ative o envio automático."
        } finally {
            if (inspectionRequest.value == request) inspectionRequest.value = null
        }
    }

    private suspend fun monitor() {
        var active: ActiveTrip? = null
        var previous: TripSample? = null
        var previousAt = 0L
        var candidate: Long? = null
        var lastProfile: Int? = null
        var liveFuel = ""
        var liveBlend: Double? = null
        var totals = TripTotals()
        var rules = AlertRules()
        var previousTemperature: Reading? = null
        var lastAlertKey: String? = null
        var wasLimited = true
        var announcedNormal = false
        var pendingHistory = HealthHistory()
        var demo = false
        var alert: String? = null
        var config = settings.value
        fun row(trip: ActiveTrip, summary: String? = null) = TripRow(trip.id, trip.startedAt,
            System.currentTimeMillis(), totals.km, totals.liters, totals.average, totals.cost, trip.vehicleId, summaryJson = summary)

        suspend fun finish(trip: ActiveTrip) {
            try {
                val seconds = (trip.lastRunningAt - trip.startMono).coerceAtLeast(0) / 1_000
                val base = trip.aggregator.summary(seconds, totals)
                val fuelKey = if (liveFuel == "GASOLINE" || liveFuel == "ETHANOL") liveFuel else
                    if (liveFuel == "BLEND") "BLEND-$liveBlend" else null
                val summary = base.copy(healthEvents = trip.healthHistory.events(), comparison =
                    fuelKey?.let { trip.healthHistory.comparison(it, base.hotIdleMap, base.hotIdleTemperature) })
                val model = FactoryVehicle.byId(trip.vehicleId) ?: return
                val queued = if (trip.lastRunningAt - trip.startMono > 120_000) diagnosis(trip.id, trip.id, model, liveFuel.ifBlank { config.fuel },
                    summary, emptyList(), "viagem") else null
                dao.finishTrip(row(trip, diagnosticJson.encodeToString(TripSummary.serializer(), summary)), queued)
                if (queued != null) queue.enqueue(queued.id)
            } catch (_: SQLiteException) {
                alert = "Falha ao finalizar a viagem no banco local."
            }
        }

        while (currentCoroutineContext().isActive) {
            val now = SystemClock.elapsedRealtime()
            val input = repository.state.value
            val isDemo = input.stage == Stage.SIMULATION
            val realLive = input.stage == Stage.LIVE
            val realId = confirmedVehicle().takeIf { realLive }
            val profile = if (isDemo) selectedId.value else realId
            val old = active
            if (old != null && (!realLive || realId != old.vehicleId)) {
                finish(old)
                active = null
                totals = TripTotals()
                liveFuel = ""
            }
            if (demo != isDemo || lastProfile != profile) {
                history.clear()
                historyVehicleId = realId
                previous = null
                candidate = null
                totals = TripTotals()
                rules = AlertRules()
                pendingHistory = HealthHistory()
                previousTemperature = null
                lastAlertKey = null
                announcedNormal = false
                alert = null
                pendingVoice.clear()
                voice?.stop()
                demo = isDemo
                lastProfile = profile
            }
            val latest = profile?.let { profileFuel(it) } ?: settings.value
            if (config != latest) {
                previous = null
                if (!latest.voice) { pendingVoice.clear(); voice?.stop() }
                config = latest
            }
            val setup = setup(profile, config)
            val data = input.telemetry
            val lastRpm = data.readings[Signal.RPM]?.takeIf { now - it.observedAtMs in 0..3_000 }
            val rpm = lastRpm?.value
            val sample = if (setup != null) data.tripSample(now, setup) else TripSample(null, null)
            val observation = AggregateInput(now, data, repository.driving.value, evidence.value)
            if (realId != null) {
                history.addLast(observation)
                while (history.firstOrNull()?.let { now - it.now > 120_000 } == true) history.removeFirst()
            }
            if (realId != null && rpm != null && rpm > 400) {
                candidate = candidate ?: now
                val from = candidate
                if (active == null && now - from >= 10_000) {
                    val started = ActiveTrip(realId, System.currentTimeMillis() - (now - from), from)
                    started.healthHistory = pendingHistory
                    active = started
                    history.filter { it.now >= from }.forEach(started.aggregator::ingest)
                    totals = TripTotals()
                    liveFuel = config.fuel
                    liveBlend = config.ethanolPercent
                    previous = null
                }
                active?.let { it.lastRunningAt = now; it.stoppedSince = null }
            } else {
                candidate = null
                active?.let { trip ->
                    trip.stoppedSince = if (rpm == 0.0) trip.stoppedSince ?: now else null
                    if (trip.stoppedSince?.let { now - it >= 15_000 } == true) {
                        finish(trip)
                        active = null
                        pendingHistory = HealthHistory()
                        previous = null
                        liveFuel = ""
                    }
                }
            }
            if (active != null || isDemo) {
                previous?.let { totals = totals.integrate(it, sample, now - previousAt, config.price) }
                previous = sample
                previousAt = now
                active?.let { trip ->
                    if (config.fuel != liveFuel || liveFuel == "BLEND" && config.ethanolPercent != liveBlend) {
                        liveFuel = "VARIABLE"
                    }
                    trip.aggregator.ingest(observation)
                    val eventCount = trip.healthHistory.eventCount
                    val checkpoint = now - trip.persistedAt
                    if (checkpoint >= 5_000 && (trip.saved != totals || trip.savedEvents != eventCount) ||
                        checkpoint >= 15_000 && eventCount > 0) {
                        try {
                            val encoded = withContext(Dispatchers.Default) {
                                val backup = trip.aggregator.summary((now - trip.startMono) / 1_000, totals)
                                    .copy(healthEvents = trip.healthHistory.events())
                                diagnosticJson.encodeToString(TripSummary.serializer(), backup)
                            }
                            dao.saveTrip(row(trip, encoded))
                            trip.saved = totals
                            trip.savedEvents = eventCount
                            trip.persistedAt = now
                        } catch (_: SQLiteException) {
                            alert = "Falha ao gravar a viagem no banco local."
                            trip.persistedAt = now
                        }
                    }
                }
            } else previous = null
            val driving = repository.driving.value
            val ect = data.freshValue(Signal.ECT, now)
            if (ect != null) previousTemperature = data.readings[Signal.ECT]
            val volts = data.freshValue(Signal.ECU_VOLTAGE, now) ?: data.freshValue(Signal.ADAPTER_VOLTAGE, now)
            val settled = driving.phase != EnginePhase.CRANKING &&
                (driving.runtimeSeconds?.let { it >= 10 } ?: true)
            rules.update(ect, rpm.takeIf { settled }, volts.takeIf { settled }, null)
            val (comparisonId, observations) = comparisons.value
            val fuelKey = if (config.fuel == "BLEND") "BLEND-${config.ethanolPercent}" else config.fuel
            val trend = if (realId == comparisonId) historyNotice(observations, fuelKey) else null
            val health = evaluateHealth(input, now, driving, evidence.value, rules.heat, previousTemperature,
                rules.chargingAlert, trend, supportedPids = repository.diagnostic.value.supportedPids)
            if (realId != null) (active?.healthHistory ?: pendingHistory).collect(now, health, data, driving)
            val limited = health.coverage != null || !realLive && !isDemo
            val newNotice = when {
                health.alertKey != null && health.alertKey != lastAlertKey ->
                    if (health.alertKey.startsWith("dtc/")) "${health.reason}. ${health.confirmed}" else health.reason
                !wasLimited && limited && !isDemo -> health.coverage ?: "Monitoramento interrompido"
                health.level == HealthLevel.NORMAL && !announcedNormal && realLive -> {
                    announcedNormal = true
                    "Monitoramento ativo. Leituras principais na faixa."
                }
                else -> null
            }
            newNotice?.let {
                alert = if (isDemo) "Simulação. $it" else it
                speak(alert.orEmpty())
            }
            lastAlertKey = health.alertKey
            wasLimited = limited
            val eco = if (setup != null && (realLive || isDemo)) EcoSnapshot.from(sample, totals, config.price) else null
            computer.value = ComputerState(sample, totals, rules.heat, alert, health.copy(eco = eco), now)
            if (!realLive && !isDemo && active == null) {
                repository.state.first {
                    it.stage != input.stage || it.detail != input.detail ||
                        it.stage == Stage.LIVE || it.stage == Stage.SIMULATION
                }
            } else {
                delay(500)
            }
        }
    }
}
