package br.com.paliodash.pro.presentation

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.paliodash.pro.data.ai.diagnosticJson
import br.com.paliodash.pro.domain.TripSummary
import br.com.paliodash.pro.data.local.MaintenanceRow
import br.com.paliodash.pro.data.local.TripCsv
import br.com.paliodash.pro.domain.FactoryVehicle
import br.com.paliodash.pro.domain.Fuel
import br.com.paliodash.pro.domain.formatInputDecimal
import br.com.paliodash.pro.domain.parseDecimal
import br.com.paliodash.pro.domain.routeBudget
import br.com.paliodash.pro.domain.maintenanceNote
import br.com.paliodash.pro.service.TripMonitor
import java.text.NumberFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@Composable
private fun LiveTripCard(monitor: TripMonitor, localOnly: Boolean, pt: Locale, money: NumberFormat) {
    val stats by monitor.state.collectAsStateWithLifecycle()
    fun display(value: Double?, unit: String) =
        value?.let { String.format(pt, "%.2f %s", it, unit) } ?: "—"
    stats.alert?.let { Text("Último aviso · $it") }
    if (!localOnly) Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Computador de bordo", style = MaterialTheme.typography.titleMedium)
            Text("Instantâneo · ${display(stats.sample.kmPerLiter, "km/L")} · ${display(stats.sample.litersPerHour, "L/h")}")
            Text("Média · ${display(stats.totals.average, "km/L")}")
            Text("Viagem · ${display(stats.totals.km, "km")} · ${display(stats.totals.liters, "L")} · ${money.format(stats.totals.cost)}")
        }
    }
}

@Composable
internal fun TripPanel(monitor: TripMonitor, withSettings: Boolean = true, localOnly: Boolean = false) {
    val pt = remember { Locale.forLanguageTag("pt-BR") }
    val money = remember { NumberFormat.getCurrencyInstance(pt) }
    fun display(value: Double?, unit: String) =
        value?.let { String.format(pt, "%.2f %s", it, unit) } ?: "—"
    var expanded by rememberSaveable { mutableStateOf(false) }
    var maintenanceExpanded by rememberSaveable { mutableStateOf(false) }
    var history by rememberSaveable { mutableStateOf(false) }
    LiveTripCard(monitor, localOnly, pt, money)
    if (!withSettings) return
    val vehicleId by monitor.selectedId.collectAsStateWithLifecycle()
    val config by monitor.settings.collectAsStateWithLifecycle()
    val distance by monitor.distance.collectAsStateWithLifecycle(0.0)
    val jobs by monitor.maintenance.collectAsStateWithLifecycle(emptyList())
    val trips by monitor.trips.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    if (config.id != vehicleId) { Text("Carregando os dados do veículo…"); return }
    val defaults = monitor.defaultsFor(vehicleId)
    if (!localOnly) {
        val routeLive by remember(monitor) {
            monitor.state.map { state ->
                val avg = state.totals.average?.takeIf { it.isFinite() }?.let { kotlin.math.round(it * 100.0) / 100.0 }
                avg to state.health.simulation
            }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(null to false)
        RoutePlanner(vehicleId, config.price, routeLive.first, routeLive.second)
    }
    val odometer = config.startingOdometer + distance
    jobs.forEach { job ->
        maintenanceNote(job.dueKm, odometer)?.let { note ->
            Text("${job.name} · $note", color = if (job.dueKm < odometer) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary)
        }
    }
    PeriodCard(monitor, vehicleId)
    fun button() = Modifier.fillMaxWidth().heightIn(min = 56.dp)
    fun number(s: String) = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
    var failure by rememberSaveable { mutableStateOf<String?>(null) }
    var savedNote by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<MaintenanceRow?>(null) }
    val context = LocalContext.current
    var exportId by rememberSaveable { mutableStateOf<Int?>(null) }
    var exportRunning by remember { mutableStateOf(false) }
    var exportNote by rememberSaveable { mutableStateOf<String?>(null) }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val id = exportId
        exportId = null
        if (uri != null && id != null) {
            exportRunning = true
            scope.launch {
                try {
                    val count = withContext(Dispatchers.IO) {
                        val rows = monitor.dao.tripsForExport(id)
                        val name = FactoryVehicle.byId(id)?.title ?: "Fiat"
                        val stream = context.contentResolver.openOutputStream(uri, "wt")
                            ?: throw java.io.IOException("O Android não abriu o arquivo para gravação.")
                        stream.bufferedWriter(Charsets.UTF_8).use { TripCsv.write(it, name, rows) }
                        rows.size
                    }
                    exportNote = "CSV salvo · $count viagens."
                } catch (_: java.io.IOException) {
                    exportNote = "Não foi possível gravar o CSV no local selecionado."
                } catch (_: SecurityException) {
                    exportNote = "O Android recusou acesso ao arquivo selecionado."
                } catch (_: android.database.sqlite.SQLiteException) {
                    exportNote = "Não foi possível ler as viagens do veículo."
                } finally {
                    exportRunning = false
                }
            }
        }
    }

    fun write(success: String, action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
                failure = null
                savedNote = success
            } catch (_: android.database.sqlite.SQLiteException) {
                savedNote = null
                failure = "Falha ao gravar no banco local."
            }
        }
    }
    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Remover manutenção?") },
            text = { Text("Remover \"${target.name}\" (próxima troca aos ${display(target.dueKm, "km")})?") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    write("Manutenção removida.") { monitor.dao.removeMaintenance(target) }
                }) { Text("Remover") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancelar") } },
        )
    }
    OutlinedButton(onClick = { expanded = !expanded }, modifier = button()) { Text("Combustível e avisos") }
    if (expanded) {
        var fuel by remember(config.fuel) { mutableStateOf(Fuel.fromName(config.fuel)) }
        var blend by remember(config.ethanolPercent) { mutableStateOf(formatInputDecimal(config.ethanolPercent)) }
        var ve by remember(config.efficiency) { mutableStateOf(formatInputDecimal(config.efficiency * 100)) }
        var price by remember(config.price) { mutableStateOf(formatInputDecimal(config.price)) }
        var voice by remember(config.voice) { mutableStateOf(config.voice) }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Fuel.entries.forEach { option ->
                FilterChip(selected = option == fuel, onClick = { fuel = option }, label = { Text(option.label) })
            }
        }
        if (fuel == Fuel.BLEND) NumberField(blend, "Etanol na mistura (%)", { blend = it })
        NumberField(ve, "Eficiência volumétrica (%)", { ve = it })
        NumberField(price, "Preço por litro (R$)", { price = it })
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = voice, onCheckedChange = { voice = it })
            Text("Avisos falados em português")
        }
        Button(onClick = {
            val e = if (fuel == Fuel.BLEND) number(blend) else config.ethanolPercent
            val v = number(ve)
            val p = number(price)
            if (e == null || e !in 0.0..100.0 || v == null || v !in 10.0..120.0 ||
                p == null || p < 0) {
                savedNote = null
                failure = "Confira o percentual da mistura, a eficiência e o preço por litro."
            } else write("Combustível e avisos salvos.") {
                monitor.dao.saveFuel(defaults, fuel.name, e, v / 100, p, voice)
            }
        }, modifier = button()) { Text("Salvar combustível e avisos") }
    }

    OutlinedButton(onClick = { maintenanceExpanded = !maintenanceExpanded }, modifier = button()) {
        Text("Odômetro e manutenção")
    }
    if (maintenanceExpanded) {
        var odo by rememberSaveable { mutableStateOf("") }
        var item by rememberSaveable { mutableStateOf("") }
        var due by rememberSaveable { mutableStateOf("") }
        Text("Odômetro estimado · ${display(odometer, "km")}")
        NumberField(odo, "Quilometragem do painel (km)", { odo = it })
        Button(onClick = {
            val km = number(odo)
            if (km == null || km < 0) {
                savedNote = null
                failure = "Informe a quilometragem que aparece no painel."
            } else write("Odômetro atualizado.") { monitor.dao.saveOdometer(defaults, km); odo = "" }
        }, modifier = button()) { Text("Atualizar odômetro") }
        HorizontalDivider()
        Text("Agendar manutenção")
        Text("Exemplo: se o painel marca 150.000 km e faltam 10.000 km para a troca, informe 160000.")
        OutlinedTextField(item, { item = it }, label = { Text("Serviço (ex. óleo, filtro, correia, velas ou aditivo)") }, singleLine = true,
            modifier = Modifier.fillMaxWidth())
        NumberField(due, "Quilometragem da próxima troca (km)", { due = it })
        Button(onClick = {
            val at = number(due)
            if (item.isBlank() || at == null || at < 0) {
                savedNote = null
                failure = "Informe o serviço e a quilometragem."
            } else write("Manutenção cadastrada.") {
                monitor.dao.addMaintenance(MaintenanceRow(name = item.trim(), dueKm = at, vehicleId = vehicleId))
                item = ""
                due = ""
            }
        }, modifier = button()) { Text("Cadastrar manutenção") }
        jobs.forEach { row ->
            Text("${row.name} · próxima troca aos ${display(row.dueKm, "km")}")
            TextButton(onClick = { pendingDelete = row }) { Text("Remover ${row.name}") }
        }
    }
    failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    savedNote?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    OutlinedButton(onClick = { history = !history }, modifier = button()) { Text("Histórico de viagens") }
    if (history) {
        if (trips.isEmpty()) Text("Nenhuma viagem gravada.")
        OutlinedButton(onClick = {
            exportId = vehicleId
            val model = FactoryVehicle.byId(vehicleId)?.name?.lowercase(Locale.ROOT) ?: "fiat"
            saveCsv.launch("dado-inteligente-dash-$model-viagens.csv")
        }, enabled = trips.isNotEmpty() && !exportRunning, modifier = button()) {
            Text(if (exportRunning) "Exportando…" else "Exportar viagens em CSV")
        }
        exportNote?.let { Text(it) }
        TripHistoryChart(trips.asReversed())
        val dates = remember { java.text.DateFormat.getDateTimeInstance(3, 3, pt) }
        trips.forEach { trip ->
            Text("${dates.format(Date(trip.startedAt))} · ${display(trip.km, "km")} · ${display(trip.liters, "L")} · ${money.format(trip.cost)}")
            val events = remember(trip.summaryJson) {
                trip.summaryJson?.let { raw -> runCatching {
                    diagnosticJson.decodeFromString(TripSummary.serializer(), raw).healthEvents
                }.getOrNull() }.orEmpty()
            }
            if (events.isNotEmpty()) {
                var showEvents by rememberSaveable(trip.id) { mutableStateOf(false) }
                TextButton(onClick = { showEvents = !showEvents }) {
                    Text(if (showEvents) "Ocultar alertas" else "Ver alertas da viagem (${events.size})")
                }
                if (showEvents) events.forEach { event ->
                    Text("${event.second / 60} min ${event.second % 60} s · ${event.reason}",
                        style = MaterialTheme.typography.titleSmall)
                    event.context.forEach { point ->
                        val offset = if (point.offsetSeconds > 0) "+${point.offsetSeconds}" else point.offsetSeconds
                        Text("$offset s · ${display(point.temperature, "°C")} · ${display(point.rpm, "rpm")} · " +
                            display(point.voltage, "V") + (point.voltageSource?.let { " · $it" } ?: ""),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun NumberField(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
}

@Composable
internal fun RoutePlanner(id: Int, price: Double, average: Double?, demo: Boolean) {
    var open by rememberSaveable(id) { mutableStateOf(false) }
    OutlinedButton(onClick = { open = !open }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text(if (open) "Fechar planejamento" else "Calcular viagem ou entrega")
    }
    if (!open) return
    val pt = remember { Locale.forLanguageTag("pt-BR") }
    val money = remember { NumberFormat.getCurrencyInstance(pt) }
    fun format(value: Double) = String.format(pt, "%.2f",value)
    var outbound by rememberSaveable(id) { mutableStateOf("") }
    var back by rememberSaveable(id) { mutableStateOf("") }
    var same by rememberSaveable(id) { mutableStateOf(false) }
    var efficiency by rememberSaveable(id) { mutableStateOf("") }
    var unit by rememberSaveable(id) { mutableStateOf("") }
    var reserve by rememberSaveable(id) { mutableStateOf("") }
    var extras by rememberSaveable(id) { mutableStateOf("") }
    var payout by rememberSaveable(id) { mutableStateOf("") }
    var minutes by rememberSaveable(id) { mutableStateOf("") }
    val distance = parseDecimal(outbound)
    val cost = if (unit.isBlank()) price else parseDecimal(unit)
    fun optional(text: String) = if (text.isBlank()) 0.0 else parseDecimal(text) ?: Double.NaN
    val route = routeBudget(distance ?: 0.0, if (same) distance ?: 0.0 else optional(back),
        parseDecimal(efficiency) ?: 0.0, cost ?: 0.0, optional(reserve), optional(extras),
        if (payout.isBlank()) null else optional(payout), if (minutes.isBlank()) null else optional(minutes))
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp),verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Quanto custa a rota?",style = MaterialTheme.typography.titleLarge)
            Text("Inclua os deslocamentos sem carga. Esta simulação não altera viagens salvas.",
                style = MaterialTheme.typography.bodySmall)
            NumberField(outbound, "Percurso de ida ou entregas (km)") { outbound = it }
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(same, { same = it })
                Text("Retorno da mesma distância")
            }
            if (!same) NumberField(back, "Retorno (km) · opcional") { back = it }
            NumberField(efficiency, "Consumo médio (km/L)") { efficiency = it }
            if (!demo && average != null && average > 0 && average.isFinite()) {
                TextButton(onClick = { efficiency = format(average) }) {
                    Text("Usar média atual · ${format(average)} km/L")
                }
            }
            NumberField(unit, if (price > 0) "R$/L · padrão ${format(price)}" else "Preço por litro (R$)") { unit = it }
            Text("Outros valores opcionais",style = MaterialTheme.typography.titleSmall)
            NumberField(reserve, "Reserva de manutenção (R$/km)") { reserve = it }
            NumberField(extras, "Pedágio, estacionamento e extras (R$)") { extras = it }
            NumberField(payout, "Valor recebido pela rota (R$)") { payout = it }
            NumberField(minutes, "Tempo total com espera (min)") { minutes = it }
            if (route == null) {
                Text("Use números sem separador de milhar. Informe distância, km/L e preço positivos. Se preencher o tempo, use mais de zero minutos.",
                    style = MaterialTheme.typography.bodySmall)
            } else {
                Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.large) {
                    Column(Modifier.padding(14.dp),verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${format(route.km)} km  ·  ${format(route.liters)} L  ·  ${money.format(route.fuel)} em combustível")
                        Text("Custo estimado · ${money.format(route.expenses)}",style = MaterialTheme.typography.titleMedium)
                        Text("${money.format(route.expenses/route.km)}/km de custo")
                        route.balance?.let { net ->
                            Text("Saldo · ${money.format(net)}",style = MaterialTheme.typography.headlineSmall,
                                color = if (net >= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                            Text(listOfNotNull(route.perKm?.let { "${money.format(it)}/km" },
                                route.perHour?.let { "${money.format(it)}/h" }).joinToString("   ·   "))
                        }
                        Text("O saldo desconta somente os custos informados.",style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            TextButton(onClick = {
                outbound = ""; back = ""; same = false; unit = ""; efficiency = ""
                reserve = ""; extras = ""; payout = ""; minutes = ""
            }) { Text("Limpar cálculo") }
        }
    }
}
