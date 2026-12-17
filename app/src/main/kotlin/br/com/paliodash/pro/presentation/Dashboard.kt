package br.com.paliodash.pro.presentation

import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.paliodash.pro.domain.*
import java.util.Locale

private data class SensorLabel(val name: String, val unit: String, val decimals: Int = 0)

@Composable
internal fun Dashboard(state: MonitorState, now: Long, viewModel: ConnectionViewModel) {
    val vehicleId by viewModel.computer.selectedId.collectAsStateWithLifecycle()
    val profile = FactoryVehicle.byId(vehicleId).takeIf { state.stage == Stage.SIMULATION || viewModel.isVehicleConfirmed }
    val driving by viewModel.driving.collectAsStateWithLifecycle()
    val telemetry = state.telemetry
    val sampleTime = maxOf(now, telemetry.readings.values.maxOfOrNull { it.observedAtMs } ?: now)
    var showSensors by rememberSaveable { mutableStateOf(false) }
    var showPids by rememberSaveable { mutableStateOf(false) }
    val active = state.stage == Stage.LIVE || state.stage == Stage.SIMULATION

    Text(profile?.title ?: "Painel Fiat", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    Text(if (!active) "Conecte o scanner ou ligue o simulador para acompanhar as leituras."
        else if (state.stage == Stage.SIMULATION) "Demonstração · ${driving.phase.label}" else driving.phase.label,
        color = MaterialTheme.colorScheme.primary)
    if (active) {
        driving.runtimeSeconds?.let { seconds ->
            Text("${seconds / 60} min ${seconds % 60} s desde a partida · ${if (driving.runtimeFromEcu) "ECU" else "observado pelo app"}",
                style = MaterialTheme.typography.bodySmall)
        }
        if (driving.phase == EnginePhase.UNKNOWN) {
            Text("Aguardando amostras. Se o motor já estava ligado, a hora da partida pode ficar indisponível.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
    if (active) {
        OutlinedButton(onClick = { showSensors = !showSensors }, modifier = Modifier.dashboardAction()) {
            Text(if (showSensors) "Ocultar sensores" else "Ver sensores e contexto")
        }
        if (showSensors) {
            for (signal in Signal.entries.filterNot { it == Signal.MIL }) {
                val value = telemetry.freshValue(signal, sampleTime)
                val presentation = signal.label()
                val assessment = telemetry.assess(signal, sampleTime, driving, profile)
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(presentation.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            Text(assessment.level.label, color = assessment.level.tint(MaterialTheme.colorScheme.onSurfaceVariant))
                        }
                        Text(value?.let { "${formatReading(it, presentation.decimals)} ${presentation.unit}" } ?: "—",
                            style = MaterialTheme.typography.headlineSmall)
                        Text(assessment.detail, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    if (state.stage == Stage.LIVE) {
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.watchPid(null) }
        DisposableEffect(viewModel) {
            onDispose { viewModel.watchPid(null) }
        }
        OutlinedButton(onClick = {
            showPids = !showPids
            if (!showPids) viewModel.watchPid(null)
        }, modifier = Modifier.dashboardAction()) {
            Text(if (showPids) "Fechar catálogo da ECU" else "Ver catálogo de PIDs da ECU")
        }
        if (showPids) {
            val codes = state.activeCodes
            Text(when {
                codes == null -> "Aguardando leitura de códigos armazenados."
                codes.isEmpty() -> "Nenhum código armazenado informado pela ECU."
                else -> "Códigos armazenados · ${codes.sorted().joinToString()}"
            })
            ObdCatalog(viewModel)
        }
    }
}

@Composable
private fun ObdCatalog(viewModel: ConnectionViewModel) {
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    val watched by viewModel.watchedPid.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    DisposableEffect(viewModel) { onDispose { viewModel.watchPid(null) } }
    val pids = remember(diagnostics.advertisedPids) { diagnostics.advertisedPids.sorted() }
    val filter = query.trim()
    if (pids.isEmpty()) {
        Text("A central ainda não enviou uma lista válida de PIDs do Modo 01.")
        return
    }
    Text("${pids.size} PIDs do Modo 01 anunciados pela ECU. Selecione um para ler a resposta em hexadecimal.")
    OutlinedTextField(query, { query = it }, label = { Text("Filtrar por nome ou código (ex. 0105)") },
        singleLine = true, modifier = Modifier.fillMaxWidth())
    val visible = remember(pids, filter) { pids.filter { pid ->
        pidCode(pid).contains(filter, ignoreCase = true) || pidLabel(pid).contains(filter, ignoreCase = true)
    } }
    if (visible.isEmpty()) Text("Nenhum PID corresponde à busca.")
    var page by remember(filter, pids) { mutableIntStateOf(0) }
    if (visible.size > 8) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { page-- }, enabled = page > 0) { Text("Anterior") }
            Text("${page+1} / ${(visible.size+7)/8}")
            TextButton(onClick = { page++ }, enabled = (page+1)*8 < visible.size) { Text("Próxima") }
        }
    }
    val shown = visible.drop(page*8).take(8)
    LaunchedEffect(shown, watched) { if (watched != null && watched !in shown) viewModel.watchPid(null) }
    shown.forEach { pid ->
        val selected = watched == pid
        OutlinedButton(onClick = { viewModel.watchPid(if (selected) null else pid) }, modifier = Modifier.dashboardAction()) {
            Text("${pidCode(pid)} · ${pidLabel(pid)}${if (selected) " · Lendo" else ""}")
        }
        if (selected) Text(diagnostics.rawPids[pid]?.let { "Última resposta · $it" } ?: "Aguardando resposta da ECU…",
            style = MaterialTheme.typography.bodyMedium)
    }
}

private fun pidCode(pid: Int) = String.format(Locale.ROOT, "01%02X", pid)
private fun pidLabel(pid: Int) = Signal.entries.firstOrNull { it.pid == pid }?.label()?.name ?: when (pid) {
    0x01 -> "Estado da injeção e monitores"
    0x02 -> "DTC do quadro congelado"
    0x03 -> "Estado do sistema de combustível"
    0x08, 0x09 -> "Ajuste de combustível do banco 2"
    0x0A -> "Pressão de combustível"
    0x12 -> "Estado do ar secundário"
    0x13, 0x1D -> "Localização das sondas"
    in 0x14..0x1B, in 0x24..0x2B, in 0x34..0x3B -> "Leitura de sonda de oxigênio"
    0x1C -> "Padrão OBD informado"
    0x21 -> "Distância com a luz de injeção acesa"
    0x22, 0x23, 0x59 -> "Pressão no trilho de combustível"
    0x31 -> "Distância desde a limpeza de falhas"
    0x3C, 0x3D, 0x3E, 0x3F -> "Temperatura do catalisador"
    0x44 -> "Relação de equivalência comandada"
    0x49, 0x4A, 0x4B -> "Posição do pedal"
    0x51 -> "Tipo de combustível"
    0x52 -> "Percentual de etanol"
    else -> "Parâmetro da ECU"
}

private fun Modifier.dashboardAction() = fillMaxWidth().heightIn(min = 56.dp)

private fun ReadingLevel.tint(neutral: Color) = when (this) {
    ReadingLevel.OK -> Color(0xFF91E5AE)
    ReadingLevel.CAUTION -> Color(0xFFFFDA8E)
    ReadingLevel.CHECK -> Color(0xFFFFA5A0)
    ReadingLevel.CONTEXT, ReadingLevel.MISSING -> neutral
}

private fun formatReading(value: Double, decimals: Int): String =
    String.format(Locale.forLanguageTag("pt-BR"), "%.${decimals}f", value)

private fun Signal.label() = when (this) {
    Signal.MIL -> SensorLabel("Luz da injeção", "", 0)
    Signal.ECT -> SensorLabel("Líquido de arrefecimento", "°C")
    Signal.RPM -> SensorLabel("Rotação", "rpm")
    Signal.SPEED -> SensorLabel("Velocidade", "km/h")
    Signal.MAP -> SensorLabel("Pressão no coletor (MAP)", "kPa")
    Signal.ADAPTER_VOLTAGE -> SensorLabel("Tensão do adaptador", "V", 2)
    Signal.ECU_VOLTAGE -> SensorLabel("Tensão da ECU", "V", 2)
    Signal.LOAD -> SensorLabel("Carga do motor", "%", 1)
    Signal.TPS -> SensorLabel("Posição da borboleta", "%", 1)
    Signal.IAT -> SensorLabel("Temperatura do ar de admissão", "°C")
    Signal.ADVANCE -> SensorLabel("Avanço de ignição", "°", 1)
    Signal.STFT -> SensorLabel("Ajuste de combustível curto", "%", 1)
    Signal.LTFT -> SensorLabel("Ajuste de combustível longo", "%", 1)
    Signal.LAMBDA_B1S1 -> SensorLabel("Sonda B1S1 (banda estreita)", "V", 2)
    Signal.FUEL_LOOP -> SensorLabel("Estado do combustível", "código")
    Signal.RUNTIME -> SensorLabel("Tempo desde a partida", "s")
    Signal.FUEL_LEVEL -> SensorLabel("Nível de combustível", "%", 1)
    Signal.BAROMETER -> SensorLabel("Pressão atmosférica", "kPa")
    Signal.MAF -> SensorLabel("Fluxo de ar (MAF)", "g/s", 2)
    Signal.AMBIENT -> SensorLabel("Temperatura externa", "°C")
    Signal.OIL_TEMP -> SensorLabel("Temperatura do óleo", "°C")
    Signal.FUEL_RATE -> SensorLabel("Vazão de combustível da ECU", "L/h", 2)
    Signal.ENGINE_TORQUE -> SensorLabel("Torque do motor informado", "%")
}
