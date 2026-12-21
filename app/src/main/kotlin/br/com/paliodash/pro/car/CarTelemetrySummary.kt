package br.com.paliodash.pro.car

import br.com.paliodash.pro.domain.HealthLevel
import br.com.paliodash.pro.domain.RadarApproach
import br.com.paliodash.pro.domain.Stage
import br.com.paliodash.pro.domain.VehicleHealth
import br.com.paliodash.pro.domain.instruments
import java.util.Locale

internal data class CarRowData(val title: String, val detail: String? = null)

internal object CarTelemetryFormatter {
    private val ptBr = Locale.forLanguageTag("pt-BR")

    fun dashboardRows(
        stage: Stage,
        health: VehicleHealth,
        gpsSpeedKmh: Int?,
        approach: RadarApproach?,
        mirrored: Boolean,
    ): List<CarRowData> {
        val data = health.instruments(gpsSpeedKmh)
        val speedText = data.speed?.let {
            val source = if (data.gps) "GPS" else "ECU"
            "$it km/h ($source)"
        } ?: "— km/h"
        val rpmText = data.rpm?.let { "${formatInt(it)} rpm" } ?: "— rpm"
        val speedRow = CarRowData(
            title = "Velocidade · $speedText",
            detail = "Rotação: $rpmText",
        )

        val ectText = data.temperature?.let { "$it °C" } ?: "—"
        val voltageText = data.voltage?.let { String.format(ptBr, "%.1f V", it) } ?: "—"
        val engineRow = CarRowData(
            title = "Motor · $ectText",
            detail = "Tensão: $voltageText",
        )

        val eco = health.eco
        val tripTitle = eco?.average?.let {
            String.format(ptBr, "Consumo · %.1f km/L (est.)", it)
        } ?: eco?.hourly?.let {
            String.format(ptBr, "Consumo · %.1f L/h (est.)", it)
        } ?: "Consumo · —"
        val tripDetail = eco?.let {
            val km = String.format(ptBr, "%.1f km", it.km)
            val inst = it.instant?.let { v -> String.format(ptBr, " · Inst. %.1f km/L", v) }.orEmpty()
            "Viagem: $km$inst"
        } ?: "Aguardando dados de consumo"
        val ecoRow = CarRowData(title = tripTitle, detail = tripDetail)

        val statusTitle = when {
            approach != null -> {
                val limit = approach.point.limitKmh?.let { " · Limite $it km/h" }.orEmpty()
                "Radar à frente · ${approach.distanceMeters} m$limit"
            }
            mirrored -> "Wi-Fi ativo · ${health.level.label}"
            stage == Stage.SIMULATION -> "Simulação · ${health.level.label}"
            stage == Stage.LIVE -> health.level.label
            stage == Stage.CONNECTING -> "Conectando por Bluetooth"
            stage == Stage.NEGOTIATING -> "Aguardando resposta da ECU"
            stage == Stage.RETRY -> "Reconectando scanner OBD"
            stage == Stage.ERROR -> "Sessão interrompida"
            else -> "Scanner desconectado"
        }
        val statusDetail = when {
            approach != null && approach.overLimit -> "Acima do limite cadastrado! Reduza."
            approach != null -> approach.point.type.label
            health.level == HealthLevel.CRITICAL || health.level == HealthLevel.ATTENTION -> health.reason
            else -> health.reason.ifBlank { "Abra o app no celular para conectar." }
        }
        val statusRow = CarRowData(title = statusTitle, detail = statusDetail)

        return listOf(speedRow, engineRow, ecoRow, statusRow)
    }

    fun radarRows(
        statusLabel: String,
        gpsSpeedKmh: Int?,
        approach: RadarApproach?,
        pointCount: Int?,
    ): List<CarRowData> {
        val statusRow = CarRowData(title = statusLabel.ifBlank { "Radares" })
        val speedRow = CarRowData(
            title = gpsSpeedKmh?.let { "Velocidade GPS · $it km/h" } ?: "Velocidade GPS · —",
        )
        val approachRow = if (approach != null) {
            val limit = approach.point.limitKmh?.let { " · Limite $it km/h" }.orEmpty()
            val alert = if (approach.overLimit) "Acima do limite cadastrado!" else approach.point.address
            CarRowData(
                title = "${approach.point.type.label} · ${approach.distanceMeters} m$limit",
                detail = alert.takeIf { it.isNotBlank() },
            )
        } else {
            CarRowData(title = "Nenhum radar detectado à frente")
        }
        val catalogRow = CarRowData(
            title = pointCount?.let { "Base offline · $it pontos" } ?: "Base de radares carregando…",
            detail = "Alertas por GPS · confira sempre a sinalização",
        )
        return listOf(statusRow, speedRow, approachRow, catalogRow)
    }

    private fun formatInt(value: Int): String = String.format(ptBr, "%,d", value)
}
