package br.com.paliodash.pro.domain

import kotlin.math.abs

internal enum class ReadingLevel(val label: String) {
    OK("Na faixa"), CAUTION("Atenção"), CHECK("Verificar"), CONTEXT("Contexto"), MISSING("Sem leitura"),
}

internal data class ReadingAssessment(val level: ReadingLevel, val detail: String)

internal fun Telemetry.assess(signal: Signal, now: Long, driving: DrivingContext = DrivingContext(), vehicle: FactoryVehicle? = FactoryVehicle.PALIO): ReadingAssessment {
    val value = freshValue(signal, now)
        ?: return ReadingAssessment(ReadingLevel.MISSING, "A ECU ainda não informou um valor recente.")
    val ect = freshValue(Signal.ECT, now)
    val rpm = freshValue(Signal.RPM, now)
    val running = rpm != null && rpm >= 400
    val warmStopped = ect != null && ect in 80.0..<100.0 && freshValue(Signal.SPEED, now) == 0.0
    val likelyIdle = warmStopped && rpm != null && rpm in 750.0..900.0
    val idleRange = when (vehicle) {
        FactoryVehicle.PALIO -> 750.0..850.0
        FactoryVehicle.STRADA -> 800.0..900.0
        else -> null
    }
    fun ok(detail: String) = ReadingAssessment(ReadingLevel.OK, detail)
    fun caution(detail: String) = ReadingAssessment(ReadingLevel.CAUTION, detail)
    fun check(detail: String) = ReadingAssessment(ReadingLevel.CHECK, detail)
    fun context(detail: String) = ReadingAssessment(ReadingLevel.CONTEXT, detail)
    val atStart = driving.phase == EnginePhase.STARTED
    val warming = driving.phase == EnginePhase.WARMING || (atStart && ect != null && ect < 80)
    val accelerating = driving.accelerating
    return when (signal) {
        Signal.MIL -> if (value == 1.0) caution("Luz da injeção informada pela ECU.") else context("Luz da injeção apagada segundo a ECU.")
        Signal.ECT -> when {
            value >= 105 -> check("Temperatura alta para o alerta do app. Confira o painel e o arrefecimento.")
            value >= 100 -> caution("Faixa de atenção do app. Observe se a temperatura continua subindo.")
            value >= 80 -> ok("Faixa de referência com motor aquecido." + when (driving.temperatureTrend) {
                TemperatureTrend.FALLING -> " A temperatura vem caindo."
                TemperatureTrend.RISING -> " A temperatura vem subindo."
                TemperatureTrend.STABLE -> " A temperatura está estável."
                TemperatureTrend.LEARNING -> ""
            })
            atStart -> context("O motor ligou recentemente. Aguarde o aquecimento e acompanhe a subida da temperatura.")
            driving.temperatureTrend == TemperatureTrend.RISING -> context("A temperatura está subindo. Aguarde o motor aquecer.")
            else -> context("Motor abaixo da faixa aquecida. Aguarde novas amostras e confira a tendência durante o uso.")
        }
        Signal.ADAPTER_VOLTAGE, Signal.ECU_VOLTAGE -> when {
            value > 14.8 -> check("Tensão elevada. Confirme a leitura nos bornes da bateria.")
            driving.phase == EnginePhase.CRANKING -> context("A tensão pode cair durante o giro de partida. Aguarde a rotação estabilizar.")
            !running -> context("Compare a carga do alternador com o motor ligado.")
            value < 12.2 -> check("Baixa com motor ligado. Confira bateria, alternador e conexões.")
            value < 13.0 && (driving.lowChargingSeconds ?: 0) >= 30 ->
                caution("A tensão está abaixo de 13 V há pelo menos 30 s. Compare nos bornes com o motor ligado.")
            value < 13.0 && atStart -> caution("Motor recém-ligado. Aguarde a carga estabilizar e observe se a tensão sobe.")
            value < 13.0 -> caution("Pode cair com carga elétrica. Aguarde novas leituras para ver se persiste.")
            else -> ok("Faixa orientativa de carga do sistema elétrico.")
        }
        Signal.RPM -> when {
            !running -> context("Referência de marcha lenta com motor ligado e aquecido.")
            atStart && !warmStopped -> context("A rotação pode ficar mais alta logo após ligar. Compare a marcha lenta depois de aquecer.")
            accelerating -> context("A velocidade está subindo. A rotação acompanha a aceleração e a marcha.")
            warmStopped && idleRange != null && value in idleRange -> ok("Referência em lenta: ${idleRange.start.toInt()}–${idleRange.endInclusive.toInt()} rpm.")
            warmStopped && idleRange != null -> caution("Com pedal solto, compare com ${idleRange.start.toInt()}–${idleRange.endInclusive.toInt()} rpm.")
            warmStopped -> context("Faixa de marcha lenta específica ainda não confirmada para este perfil.")
            else -> context("A rotação varia com a marcha, a aceleração e o aquecimento.")
        }
        Signal.MAP -> when {
            accelerating -> context("A velocidade está subindo. Abrir a borboleta costuma aumentar a pressão no coletor.")
            driving.phase == EnginePhase.OFF -> context("Com o motor parado, compare a pressão com a atmosférica, se disponível.")
            !likelyIdle -> context("A pressão muda com borboleta, rotação e altitude. Compare em lenta estabilizada.")
            value in 25.0..50.0 -> ok("Faixa orientativa em marcha lenta quente. A altitude influencia a leitura.")
            else -> caution("Se persistir em lenta estável, vale conferir admissão e sensor MAP.")
        }
        Signal.LTFT, Signal.STFT -> when {
            warming -> context("Aguarde o aquecimento antes de interpretar os ajustes de mistura.")
            !likelyIdle -> context("Compare com o motor quente, em lenta estável e após adaptação ao combustível.")
            abs(value) <= 10 -> ok("Correção dentro da faixa de triagem de ±10%.")
            signal == Signal.STFT -> caution("Correções momentâneas são comuns. Observe a tendência e compare com LTFT.")
            else -> caution("Se a correção persistir, vale verificar mistura, admissão e alimentação.")
        }
        Signal.SPEED -> context(if (value == 0.0) "Veículo parado segundo a ECU." else
            if (accelerating) "A velocidade aumentou nos últimos segundos." else "Veículo em movimento segundo a ECU.")
        Signal.LOAD -> context(if (accelerating) "A carga pode subir com a aceleração observada."
            else if (likelyIdle) "Em lenta, ar-condicionado e outras cargas podem alterar a leitura."
            else "A carga depende da marcha, da inclinação e da posição do pedal.")
        Signal.TPS -> context(if (accelerating) "Compare a abertura com o aumento de velocidade."
            else if (likelyIdle) "Em lenta, o valor absoluto pode ficar acima de zero."
            else "O valor absoluto depende do pedal e da calibração.")
        Signal.IAT -> context(if (driving.phase == EnginePhase.OFF || likelyIdle) "Parado, o calor do cofre pode elevar a temperatura do ar."
            else "Em movimento, compare com a temperatura externa quando disponível.")
        Signal.ADVANCE -> context(if (warming) "A estratégia de ignição pode variar durante o aquecimento."
            else if (accelerating) "O avanço muda com carga e rotação durante a aceleração."
            else "Compare em condições semelhantes de carga, rotação e combustível.")
        Signal.LAMBDA_B1S1 -> context(if (freshValue(Signal.FUEL_LOOP, now) == 2.0)
            "B1S1 de banda estreita em malha fechada. Avalie a variação ao longo de várias leituras."
            else "Aguarde o aquecimento e confirme a malha fechada antes de interpretar a tensão.")
        Signal.FUEL_LOOP -> context(if (value == 2.0) "Malha fechada." else "Estado OBD: ${value.toInt()}. Aguarde malha fechada para avaliar trims.")
        Signal.RUNTIME -> context(if (atStart) "A ECU indica que a partida ocorreu há menos de um minuto."
            else "Tempo desde a partida informado pela ECU.")
        Signal.FUEL_LEVEL -> if (value <= 12) caution("Nível baixo indicado pela ECU. Confirme no marcador do painel.")
            else context("A leitura pode oscilar com inclinação ou movimento do combustível.")
        Signal.BAROMETER -> context("A pressão atmosférica varia com a altitude e o clima.")
        Signal.MAF -> context(if (accelerating) "O fluxo de ar tende a subir com a aceleração."
            else "Fluxo de ar informado pela ECU, quando esse PID está disponível.")
        Signal.AMBIENT -> context("Temperatura externa informada pela ECU. A exposição ao sol pode influenciar a leitura.")
        Signal.OIL_TEMP -> context(if (warming) "O óleo pode demorar mais a aquecer que o líquido de arrefecimento."
            else "Compare a evolução com carga e tempo de funcionamento.")
        Signal.FUEL_RATE -> context(if (likelyIdle) "Em lenta, pode haver consumo por hora mesmo com velocidade zero."
            else "Vazão informada pela ECU; o computador de bordo também mostra a estimativa.")
        Signal.ENGINE_TORQUE -> context(if (accelerating) "A carga e a aceleração podem elevar o torque informado."
            else "Torque informado pela ECU em percentual de sua referência.")
    }
}
