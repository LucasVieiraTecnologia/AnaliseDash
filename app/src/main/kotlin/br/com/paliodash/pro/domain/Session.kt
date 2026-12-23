package br.com.paliodash.pro.domain

import java.security.MessageDigest
import kotlinx.serialization.Serializable

@Serializable
internal data class EcoSnapshot(
    val instant: Double?, val hourly: Double?, val average: Double?, val km: Double,
    val price: Double?, val perKm: Double?, val liters: Double, val coveredKm: Double
) {
    fun valid() = listOfNotNull(instant, hourly, average, km, price, perKm, liters, coveredKm)
        .all { it.isFinite() && it >= 0 } && coveredKm <= km + .00001

    companion object {
        fun from(sample: TripSample, totals: TripTotals, price: Double): EcoSnapshot? {
            val unit = price.takeIf { it.isFinite() && it > 0 }
            return EcoSnapshot(sample.kmPerLiter, sample.litersPerHour, totals.average,
                totals.km, unit, unit?.let { totals.costPerKm(it) }, totals.liters,
                totals.comparableKm).takeIf { it.valid() }
        }
    }
}

internal enum class LinkStep(val title: String, val help: String) {
    OFF("Scanner desconectado","Busque o adaptador ou use o espelho Wi-Fi."),
    DEMO("Simulador","Os valores são de demonstração."),
    SCAN("Busca Bluetooth","Escolha o seu adaptador na lista."),
    PAIR("Bluetooth","Conectando ao adaptador selecionado."),
    ECU("Identificação da ECU","O Bluetooth respondeu. Aguardando dados do carro."),
    LIVE("OBD ativo","Recebendo dados diretamente do veículo."),
    RETRY("Tentando reconectar","Confira se o adaptador continua ligado e se outro app está usando o scanner."),
    ERROR("Sessão interrompida","Confira as permissões, o Bluetooth e a ignição antes de tentar novamente."),
    WAIT("Conectando ao Galaxy","Aguardando a primeira resposta da rede local."),
    WIFI("Espelho ativo","A central recebe os dados do Galaxy por Wi-Fi."),
    WIFI_NO_OBD("Wi-Fi ativo, sem OBD","O Galaxy respondeu. Confira a conexão com o scanner no celular."),
    NETWORK("Sem resposta do Galaxy","Confira o IP, a rede e se o compartilhamento continua ativo no Galaxy."),
    KEY("Chave recusada","Encerre o espelho e informe novamente a chave exibida no Galaxy."),
    VERSION("Formato incompatível","Atualize os dois aparelhos para a mesma versão."),
    STALE("Dados atrasados","O Galaxy respondeu com dados antigos. Confira o monitoramento no celular.")
}

internal fun linkStep(stage: Stage, scanning: Boolean, remote: LinkStep?): LinkStep {
    if (remote != null) return remote
    if (scanning) return LinkStep.SCAN
    return when (stage) {
        Stage.IDLE -> LinkStep.OFF
        Stage.SIMULATION -> LinkStep.DEMO
        Stage.CONNECTING -> LinkStep.PAIR
        Stage.NEGOTIATING -> LinkStep.ECU
        Stage.LIVE -> LinkStep.LIVE
        Stage.RETRY -> LinkStep.RETRY
        Stage.ERROR -> LinkStep.ERROR
    }
}

internal data class LinkEvent(val step: LinkStep, val at: Long)
internal fun List<LinkEvent>.record(step: LinkStep, now: Long): List<LinkEvent> =
    if (firstOrNull()?.step == step) this else listOf(LinkEvent(step,now)) + take(11)

internal fun VehicleHealth.forMirror(stage: Stage, ageMs: Long, allowSimulation: Boolean = false): VehicleHealth = when {
    stage == Stage.SIMULATION && allowSimulation && simulation -> {
        if (ageMs !in 0..2500) VehicleHealth(reason = LinkStep.STALE.help, delayed = true)
        else copy(obdAvailable = true)
    }
    stage != Stage.LIVE || simulation -> VehicleHealth(reason = LinkStep.WIFI_NO_OBD.help, obdAvailable = false)
    ageMs !in 0..2500 -> VehicleHealth(reason = LinkStep.STALE.help, delayed = true)
    else -> copy(obdAvailable = true)
}

internal fun VehicleHealth.mirrorStep(): LinkStep = when {
    delayed -> LinkStep.STALE
    obdAvailable == false -> LinkStep.WIFI_NO_OBD
    else -> LinkStep.WIFI
}

private val HEX_KEY_32 = Regex("[0-9a-fA-F]{32}")
private val PIN_4_DIGITS = Regex("[0-9]{4}")

internal fun normalizedKey(raw: String): String? = raw.filterNot { it.isWhitespace() || it == '-' }
    .takeIf(HEX_KEY_32::matches)

internal fun normalizedPin(raw: String): String? = raw.filterNot(Char::isWhitespace)
    .takeIf(PIN_4_DIGITS::matches)

internal fun mirrorKeyFromCode(raw: String): ByteArray? {
    normalizedPin(raw)?.let { pin ->
        return MessageDigest.getInstance("SHA-256")
            .digest("paliodash-mirror-v1:$pin".toByteArray(Charsets.UTF_8))
            .copyOf(16)
    }
    return normalizedKey(raw)?.chunked(2)?.map { it.toInt(16).toByte() }?.toByteArray()
}

internal enum class ObdProtocolMode(val label: String) {
    AUTO("Automático (todos os carros)"),
    KWP_FAST("KWP2000 rápido (Fiat Palio / Fire)"),
    KWP_5BAUD("KWP2000 5-baud (Fiat / VW / GM K-Line)"),
    ISO_9141("ISO 9141-2 (carros pré-CAN / importados)"),
    CAN_500("CAN 500 kbps (Argo / carros 2012+)"),
    CAN_250("CAN 250 kbps");

    companion object {
        fun fromName(name: String?): ObdProtocolMode = entries.firstOrNull { it.name == name } ?: AUTO
    }
}
