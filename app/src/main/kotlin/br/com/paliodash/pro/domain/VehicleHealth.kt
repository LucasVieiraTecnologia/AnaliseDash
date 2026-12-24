package br.com.paliodash.pro.domain

import kotlinx.serialization.Serializable

@Serializable
internal enum class HealthLevel(val label: String) {
    LIMITED("Monitoramento limitado"), WARMING("Aquecendo"),
    NORMAL("Normal no que foi monitorado"), ATTENTION("Atenção"), CRITICAL("Crítico"),
}

@Serializable
internal data class HealthReading(val value: Double, val ageSeconds: Long, val source: String)

@Serializable
internal data class VehicleHealth(
    val level: HealthLevel = HealthLevel.LIMITED,
    val reason: String = "Scanner desconectado",
    val temperature: HealthReading? = null,
    val voltage: HealthReading? = null,
    val rpm: HealthReading? = null,
    val coverage: String? = null,
    val confirmed: String = "Ainda não consultado",
    val pending: String = "Ainda não consultado",
    val simulation: Boolean = false,
    val alertKey: String? = null,
    val readiness: String? = null,
    val speed: HealthReading? = null,
    val eco: EcoSnapshot? = null,
    val obdAvailable: Boolean? = null,
    val delayed: Boolean = false,
)

internal fun evaluateHealth(
    state: MonitorState, now: Long, driving: DrivingContext, evidence: ObdEvidence,
    heat: Heat, previousTemperature: Reading?, chargingAlert: String?, trend: String?,
    supportedPids: Set<Int> = emptySet(),
): VehicleHealth {
    val simulation = state.stage == Stage.SIMULATION
    if (state.stage != Stage.LIVE && !simulation) {
        val reason = when (state.stage) {
            Stage.CONNECTING, Stage.NEGOTIATING -> "Aguardando comunicação com o carro"
            Stage.RETRY -> "Comunicação perdida · reconectando"
            Stage.ERROR -> state.detail ?: "A comunicação com o scanner foi interrompida"
            else -> "Scanner desconectado"
        }
        return VehicleHealth(reason = reason)
    }
    val data = state.telemetry
    fun reading(signal: Signal): HealthReading? {
        val value = data.freshValue(signal, now) ?: return null
        val age = (now - data.readings.getValue(signal).observedAtMs) / 1_000
        return HealthReading(value, age, if (signal == Signal.ADAPTER_VOLTAGE) "Adaptador (ATRV)" else "ECU")
    }
    fun codeStatus(codes: Set<String>?, checkedAt: Long?): String = when {
        checkedAt == null -> "Ainda não consultado"
        codes == null -> "Sem resposta válida"
        codes.isEmpty() -> "Sem códigos registrados"
        else -> codes.sorted().joinToString(", ")
    }
    val ect = reading(Signal.ECT)
    val rpm = reading(Signal.RPM)
    val voltage = reading(Signal.ECU_VOLTAGE) ?: reading(Signal.ADAPTER_VOLTAGE)
    val knownSupport = supportedPids.isNotEmpty()
    val ectSupported = !knownSupport || (Signal.ECT.pid?.let { it in supportedPids } == true)
    val rpmSupported = !knownSupport || (Signal.RPM.pid?.let { it in supportedPids } == true)
    val obdBr1Minimal = knownSupport && !ectSupported && !rpmSupported
    val coverage = when {
        obdBr1Minimal && voltage == null -> "Aguardando tensão do adaptador"
        obdBr1Minimal -> "OBDBr-1 K-Line ativo · injeção, falhas e tensão monitorados (RPM/temp fora do OBD-II padrão desta ECU)"
        ectSupported && ect == null && previousTemperature != null -> {
            val age = (now - previousTemperature.observedAtMs).coerceAtLeast(0) / 1_000
            "Temperatura sem leitura · último valor ${previousTemperature.value.toInt()} °C há ${age} s"
        }
        ectSupported && ect == null -> "Aguardando temperatura da ECU"
        rpmSupported && rpm == null -> "Rotação indisponível"
        voltage == null -> "Tensão indisponível"
        !ectSupported -> "Rotação e tensão ativas · temperatura fora do OBD-II padrão desta ECU"
        !rpmSupported -> "Temperatura e tensão ativas · rotação fora do OBD-II padrão desta ECU"
        else -> null
    }
    val speed = reading(Signal.SPEED)
    fun result(level: HealthLevel, reason: String, key: String? = null) = VehicleHealth(
        level = level,
        reason = reason,
        temperature = ect,
        voltage = voltage,
        rpm = rpm,
        coverage = coverage,
        confirmed = codeStatus(evidence.confirmed, evidence.confirmedAtMs),
        pending = codeStatus(evidence.pending, evidence.pendingAtMs),
        simulation = simulation,
        alertKey = key,
        readiness = evidence.readiness?.takeIf { data.freshValue(Signal.MIL, now) != null },
        speed = speed,
    )
    return when {
        ect != null && heat == Heat.CRITICAL -> result(HealthLevel.CRITICAL, "Temperatura crítica pela referência do app", "heat-critical")
        ect != null && heat == Heat.HIGH -> result(HealthLevel.ATTENTION, "Temperatura acima da faixa de acompanhamento", "heat-high")
        chargingAlert != null && voltage != null -> result(HealthLevel.ATTENTION, chargingAlert, "voltage")
        data.freshValue(Signal.MIL, now) == 1.0 -> result(HealthLevel.ATTENTION, "Luz da injeção acesa segundo a ECU", "mil")
        !evidence.confirmed.isNullOrEmpty() -> result(HealthLevel.ATTENTION, "Códigos confirmados na ECU", "dtc/${evidence.confirmed.sorted().joinToString()}")
        !evidence.pending.isNullOrEmpty() -> result(HealthLevel.ATTENTION, "Códigos pendentes na ECU", "pending-dtc/${evidence.pending.sorted().joinToString()}")
        coverage != null -> result(
            HealthLevel.LIMITED,
            if (obdBr1Minimal) "OBDBr-1 conectado · injeção e tensão monitoradas" else "Leitura parcial dos sensores",
        )
        rpm?.value == 0.0 -> result(HealthLevel.LIMITED, "Motor desligado · aguardando partida")
        driving.phase == EnginePhase.CRANKING -> result(HealthLevel.LIMITED, "Partida em andamento")
        ect != null && ect.value < 80 -> result(HealthLevel.WARMING, "Motor em aquecimento")
        trend != null -> result(HealthLevel.ATTENTION, trend, "history")
        else -> result(HealthLevel.NORMAL, "Temperatura, rotação e tensão disponíveis")
    }
}
