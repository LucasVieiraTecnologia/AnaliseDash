package br.com.paliodash.pro.presentation

import android.database.sqlite.SQLiteException
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.paliodash.pro.data.ai.DiagnosisInput
import br.com.paliodash.pro.data.ai.StructuredDiagnosis
import br.com.paliodash.pro.data.ai.diagnosticJson
import br.com.paliodash.pro.data.local.DiagnosisRow
import br.com.paliodash.pro.data.local.TripRow
import br.com.paliodash.pro.domain.Stage
import br.com.paliodash.pro.domain.VehicleSelectionState
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VehicleSelector(viewModel: ConnectionViewModel, stage: Stage) {
    val profiles by viewModel.profiles.collectAsStateWithLifecycle(emptyList())
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    var asked by remember { mutableStateOf<VehicleSelectionState.ManualSelectionRequired?>(null) }
    var pendingReplacement by remember { mutableStateOf<Int?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var show by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val manual = selection as? VehicleSelectionState.ManualSelectionRequired
    val connected = stage == Stage.CONNECTING || stage == Stage.LIVE || stage == Stage.NEGOTIATING || stage == Stage.RETRY
    LaunchedEffect(manual, connected) {
        if (manual != null && connected && asked != manual) {
            asked = manual
            show = true
        }
        if (manual == null && connected && selection !is VehicleSelectionState.Detecting) show = false
    }
    val profile = profiles.firstOrNull { it.isLastSelected }
    fun pick(id: Int, replace: Boolean = false, bindVin: Boolean = true) {
        if (choosing) return
        choosing = true
        scope.launch {
            try {
                if (viewModel.chooseVehicle(id, replace, bindVin)) {
                    show = false
                    failure = null
                    pendingReplacement = null
                } else if (manual?.identity?.vin != null) pendingReplacement = id
                else failure = "Não foi possível selecionar este perfil."
            } catch (_: SQLiteException) {
                failure = "Não foi possível salvar o vínculo do veículo."
            } finally {
                choosing = false
            }
        }
    }
    TextButton(
        onClick = { show = true },
        enabled = true,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(if (connected && manual != null) "Confirmar veículo conectado"
            else profile?.name ?: "Selecionar veículo", maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
    }
    if (show) {
        ModalBottomSheet(onDismissRequest = { show = false }) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Selecione o veículo", style = MaterialTheme.typography.titleLarge)
                manual?.identity?.let { identified ->
                    val vin = identified.vin
                    Text(if (vin != null) "Chassi •••${vin.takeLast(5)} detectado. Confirme o modelo para vincular."
                        else "Selecione o modelo. A central não retornou um VIN utilizável.")
                    if (identified.protocol != null) Text("Protocolo do adaptador · ${identified.protocol}")
                    if (identified.calibrationIds.isNotEmpty()) Text("Calibração · ${identified.calibrationIds.joinToString()}")
                }
                profiles.forEach { row ->
                    OutlinedButton(onClick = { pick(row.id) }, enabled = !choosing,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                        Text(row.name + if (row.id == manual?.suggested || row.isLastSelected) " · Último usado" else "")
                    }
                }
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    pendingReplacement?.let { id ->
        AlertDialog(onDismissRequest = { pendingReplacement = null },
            title = { Text("Trocar o chassi vinculado?") },
            text = { Text("Este perfil já pertence a outro chassi. Troque o vínculo ou use apenas para esta leitura sem alterar o chassi salvo.") },
            confirmButton = { TextButton(onClick = { pick(id, replace = true) }, enabled = !choosing) { Text("Trocar vínculo") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { pick(id, replace = false, bindVin = false) }, enabled = !choosing) { Text("Usar sem vincular") }
                    TextButton(onClick = { pendingReplacement = null }) { Text("Cancelar") }
                }
            })
    }
}

@Composable
internal fun DiagnosisPanel(viewModel: ConnectionViewModel, stage: Stage) {
    val diagnoses by viewModel.computer.diagnoses.collectAsStateWithLifecycle(emptyList())
    val vehicleId by viewModel.computer.selectedId.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val automatic by viewModel.automaticSending.collectAsStateWithLifecycle()
    val configured by viewModel.keyConfigured.collectAsStateWithLifecycle()
    val busy by viewModel.diagnosisBusy.collectAsStateWithLifecycle()
    val note by viewModel.diagnosisMessage.collectAsStateWithLifecycle()
    var confirmAutomatic by rememberSaveable { mutableStateOf(false) }
    var keyEditor by rememberSaveable { mutableStateOf(false) }
    var token by remember { mutableStateOf("") }
    var symptoms by remember(vehicleId) { mutableStateOf(setOf<String>()) }
    val options = listOf("Consumo alto", "Motor falhando", "Marcha lenta irregular", "Dificuldade na partida", "Pipocos", "Temperatura alta")
    var showSettings by rememberSaveable { mutableStateOf(false) }
    Text("Diagnóstico do veículo", style = MaterialTheme.typography.titleLarge)
    if (confirmAutomatic) {
        AlertDialog(
            onDismissRequest = { confirmAutomatic = false },
            title = { Text("Ativar envio automático?") },
            text = { Text("Os resumos pendentes e os novos poderão ser enviados à Anthropic quando houver internet.") },
            confirmButton = { TextButton(onClick = {
                viewModel.changeAutomatic(true)
                confirmAutomatic = false
            }) { Text("Ativar") } },
            dismissButton = { TextButton(onClick = { confirmAutomatic = false }) { Text("Cancelar") } },
        )
    }
    Text("Sintomas observados", style = MaterialTheme.typography.titleMedium)
    options.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { symptom ->
                FilterChip(selected = symptom in symptoms, onClick = {
                    symptoms = if (symptom in symptoms) symptoms - symptom else symptoms + symptom
                }, label = { Text(symptom) }, modifier = Modifier.weight(1f))
            }
        }
    }
    val confirmed = selection is VehicleSelectionState.Confirmed || selection is VehicleSelectionState.AutoDetected
    Button(onClick = { viewModel.diagnose(symptoms.sorted()) }, enabled = stage == Stage.LIVE && confirmed && !busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text(if (busy) "Preparando diagnóstico…" else "Coletar resumo do scanner")
    }
    if (stage != Stage.LIVE || !confirmed) Text("Conecte o scanner e confirme o veículo para coletar um diagnóstico.")
    note?.let { Text(it) }
    Text("Histórico de diagnósticos", style = MaterialTheme.typography.titleLarge)
    if (diagnoses.none { it.vehicleId == vehicleId }) Text("Nenhum diagnóstico para este veículo.")
    diagnoses.filter { it.vehicleId == vehicleId }.forEach { row ->
        key(row.id) { DiagnosisCard(row, viewModel::sendDiagnosis, configured, automatic) }
    }
    OutlinedButton(onClick = { showSettings = !showSettings }, modifier = Modifier.fillMaxWidth()) {
        Text(if (showSettings) "Fechar configurações da IA" else "Configurações da IA")
    }
    if (showSettings) {
        Text("Os resumos ficam no aparelho. Você pode enviar um por vez ou ativar o envio automático. A API pode cobrar pelo processamento.")
        OutlinedButton(onClick = { keyEditor = !keyEditor }) { Text(if (configured) "Gerenciar chave da API" else "Configurar chave da API") }
        if (keyEditor) {
            OutlinedTextField(token, { token = it }, label = { Text("Chave pessoal Anthropic") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    autoCorrectEnabled = false, keyboardType = androidx.compose.ui.text.input.KeyboardType.Password),
                modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { viewModel.updateKey(token); token = "" }, enabled = token.isNotBlank()) { Text("Salvar chave") }
                if (configured) TextButton(onClick = { viewModel.updateKey(null) }) { Text("Remover chave") }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Enviar resumos automaticamente", modifier = Modifier.weight(1f))
            Switch(checked = automatic, enabled = configured || automatic, onCheckedChange = { enabled ->
                if (enabled) confirmAutomatic = true else viewModel.changeAutomatic(false)
            })
        }
        if (!configured) Text("Configure sua chave para enviar. Os resumos continuam disponíveis no aparelho.")
    }
}

@Composable
private fun DiagnosisCard(row: DiagnosisRow, send: (String) -> Unit, configured: Boolean, automatic: Boolean) {
    val output = remember(row.outputJson) {
        row.outputJson?.let { runCatching { diagnosticJson.decodeFromString<StructuredDiagnosis>(it) }.getOrNull() }
    }
    val input = remember(row.inputJson) {
        runCatching { diagnosticJson.decodeFromString<DiagnosisInput>(row.inputJson) }.getOrNull()
    }
    var localDetails by rememberSaveable(row.id) { mutableStateOf(false) }
    var detail by rememberSaveable(row.id) { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            val summary = input?.resumo
            val primaryCodes = summary?.confirmedDtcs.orEmpty()
            val pendingCodes = summary?.pendingDtcs.orEmpty()
            val headline = when {
                primaryCodes.isNotEmpty() -> "Confirmados · ${primaryCodes.joinToString()}"
                pendingCodes.isNotEmpty() -> "Pendentes · ${pendingCodes.joinToString()}"
                summary?.confirmedDtcs != null && summary.pendingDtcs != null -> "Nenhum código registrado"
                else -> "Consulta de códigos incompleta"
            }
            Text(headline, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, java.util.Locale.forLanguageTag("pt-BR")) }
            Text(dateFormat.format(Date(row.createdAt)), style = MaterialTheme.typography.bodySmall)
            val heading = when (row.status) {
                "COMPLETE" -> if (output != null) "Análise concluída" else "Concluído"
                "FAILED" -> "Análise interrompida"
                else -> if (configured && automatic) "Na fila de envio" else "Resumo salvo no celular"
            }
            Text(heading, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val readings = listOf("ect_c" to "temperatura", "rpm" to "rotação", "kmh" to "velocidade",
                "atrv_v" to "tensão do adaptador", "ecu_v" to "tensão da ECU")
                .filter { (field, _) -> summary?.ranges?.containsKey(field) == true }.joinToString { it.second }
            if (readings.isNotEmpty()) Text("Leituras coletadas · $readings", style = MaterialTheme.typography.bodySmall)
            output?.let { Text(it.resumo_curto) }
            row.error?.let { Text(it) }
            input?.let { snapshot ->
                TextButton(onClick = { localDetails = !localDetails }) {
                    Text(if (localDetails) "Ocultar resumo local" else "Ver resumo local")
                }
                if (localDetails) {
                    val summary = snapshot.resumo
                    Text("${snapshot.veiculo} · ${snapshot.combustivel}")
                    Text("${summary.seconds / 60} min ${summary.seconds % 60} s · ${summary.km} km")
                    Text("DTCs confirmados · ${summary.confirmedDtcs.displayCodes()}")
                    Text("DTCs pendentes · ${summary.pendingDtcs.displayCodes()}")
                    summary.ranges["ect_c"]?.let { Text("Arrefecimento · ${it.min} a ${it.max} °C") }
                    summary.ranges["atrv_v"]?.let { Text("Tensão no adaptador · ${it.min} a ${it.max} V") }
                }
            }
            output?.let { report ->
                TextButton(onClick = { detail = !detail }) { Text(if (detail) "Ocultar análise" else "Detalhes da análise") }
                if (detail) {
                    report.confianca?.let { Text("Confiança · ${it.name.lowercase()}") }
                    Text(report.proxima_acao, color = MaterialTheme.colorScheme.primary)
                    if ((row.cachedInputTokens ?: 0) > 0) Text("Contexto reutilizado · ${row.cachedInputTokens} tokens de cache")
                    Text(report.analise_mistura_combustivel)
                    report.anomalias_detectadas.forEach {
                        Text("${it.sensor} · ${it.gravidade.name}\nObservado: ${it.valor_observado}\nReferência: ${it.referencia_veiculo}")
                    }
                    report.possiveis_causas.forEach { Text("• $it") }
                }
            }
            if (configured && row.status in setOf("FAILED", "PENDING_ANALYSIS")) {
                TextButton(onClick = { send(row.id) }) {
                    Text(if (row.status == "FAILED") "Tentar novamente" else "Enviar este resumo")
                }
            }
        }
    }
}

private fun List<String>?.displayCodes(): String = when {
    this == null -> "indisponível"
    isEmpty() -> "nenhum informado"
    else -> joinToString()
}

@Composable
internal fun TripHistoryChart(trips: List<TripRow>) {
    val data = trips.mapNotNull { it.average }.takeLast(12)
    if (data.size < 2) return
    val pt = remember { java.util.Locale.forLanguageTag("pt-BR") }
    val tint = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val low = data.minOrNull() ?: return
    val high = data.maxOrNull() ?: return
    Text("Consumo médio nas últimas ${data.size} viagens")
    Canvas(Modifier.fillMaxWidth().height(92.dp)) {
        drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        val spread = (high - low).coerceAtLeast(0.1)
        val points = data.mapIndexed { i, avg ->
            Offset(5.dp.toPx() + (size.width - 10.dp.toPx()) * i / (data.size - 1),
                (size.height * (0.9 - 0.75 * (avg - low) / spread)).toFloat())
        }
        points.zipWithNext().forEach { (a, b) -> drawLine(tint, a, b, 2.dp.toPx()) }
        points.forEach { drawCircle(tint, radius = 3.dp.toPx(), center = it) }
    }
    Text("De ${String.format(pt, "%.1f", low)} a ${String.format(pt, "%.1f", high)} km/L", style = MaterialTheme.typography.bodySmall)
}
