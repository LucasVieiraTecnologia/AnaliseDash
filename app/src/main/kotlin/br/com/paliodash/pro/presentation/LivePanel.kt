package br.com.paliodash.pro.presentation

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import br.com.paliodash.pro.domain.*
import br.com.paliodash.pro.service.TripMonitor
import java.util.Locale
import kotlinx.coroutines.delay

private val brazil = Locale.forLanguageTag("pt-BR")
private fun Double?.num(digits: Int = 1) = this?.takeIf { it.isFinite() }?.let {
    String.format(brazil, "%.${digits}f", it)
} ?: "—"

@Composable
internal fun rememberHistory(data: Instruments, source: String?): State<List<Frame>> {
    val lifecycle = LocalLifecycleOwner.current
    val latest by rememberUpdatedState(data)
    val frames = remember(source) { mutableStateOf(emptyList<Frame>()) }
    LaunchedEffect(source, lifecycle) {
        if (source == null) return@LaunchedEffect
        val history = DashHistory()
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                frames.value = history.add(Frame(SystemClock.elapsedRealtime(), latest))
                delay(1000)
            }
        }
    }
    return frames
}

@Composable
internal fun StylePicker(face: Face, choose: (Face) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cols = if (maxWidth.value >= 318 * LocalDensity.current.fontScale) 4 else 2
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Face.entries.chunked(cols).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { item ->
                        val active = item == face
                        OutlinedButton(onClick = { choose(item) },
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                contentColor = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant),
                            modifier = Modifier.weight(1f).heightIn(min=48.dp),contentPadding = PaddingValues(3.dp)) {
                            Text(item.label, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TrendCard(frames: List<Frame>, health: VehicleHealth) {
    var trace by rememberSaveable { mutableStateOf(Trace.COOLANT) }
    val chart = remember(frames, trace) { frames.plot(trace) }
    val color = when (trace) {
        Trace.COOLANT -> Color(0xFFFFC975)
        Trace.VOLTS -> Color(0xFF50F2C2)
        Trace.SPEED -> Color(0xFF81BDFF)
        Trace.ROTATION -> Color(0xFFB9AAFF)
    }
    val current = frames.lastOrNull()?.data
    val reading = when (trace) {
        Trace.COOLANT -> health.temperature
        Trace.ROTATION -> health.rpm
        Trace.VOLTS -> health.voltage
        Trace.SPEED -> health.speed
    }
    val digits = if (trace == Trace.VOLTS) 2 else 0
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Últimos 60 segundos", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = if (maxWidth.value >= 392 * LocalDensity.current.fontScale) 4 else 2
                Column {
                    Trace.entries.chunked(columns).forEach { group ->
                        Row(Modifier.fillMaxWidth()) {
                            group.forEach { t ->
                                TextButton(onClick = { trace = t }, modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(2.dp),
                                    colors = ButtonDefaults.textButtonColors(
                                        containerColor = if (trace == t) color.copy(alpha=.14f) else Color.Transparent,
                                        contentColor = if (trace == t) color else MaterialTheme.colorScheme.onSurfaceVariant
                                    )) { Text(t.title) }
                            }
                        }
                    }
                }
            }
            val origin = when {
                trace == Trace.SPEED && current?.gps == true -> "GPS"
                reading == null -> "Sem leitura atual"
                health.simulation -> "Simulação"
                else -> "${reading.source} · há ${reading.ageSeconds} s"
            }
            Text("${current?.let(trace::value).num(digits)} ${trace.unit}  ·  $origin", color = color,
                style = MaterialTheme.typography.titleMedium)
            if (chart != null) {
                val now = frames.last().time
                Canvas(Modifier.fillMaxWidth().height(108.dp).padding(4.dp)) {
                    repeat(5) {
                        val y = size.height * it / 4
                        drawLine(Color(0xFF314459), Offset(0f,y), Offset(size.width,y),1.dp.toPx())
                    }
                    var previous = Offset.Zero
                    chart.points.forEach { p ->
                        val pos = Offset(size.width * (1f - (now - p.time)/60000f),
                            size.height * ((chart.top - p.value)/(chart.top - chart.bottom)).toFloat())
                        if (p.linked) drawLine(color,previous,pos,2.5.dp.toPx(),StrokeCap.Round)
                        else drawCircle(color,2.dp.toPx(),pos)
                        previous = pos
                    }
                    drawCircle(color,4.dp.toPx(),previous)
                }
                Text("Mín. ${chart.min.num(digits)}  ·  Máx. ${chart.max.num(digits)} ${trace.unit}",
                    style = MaterialTheme.typography.labelLarge)
            } else Text("Aguardando dados para o gráfico.")
        }
    }
}

@Composable
internal fun EconomyPanel(eco: EcoSnapshot, remote: Boolean) {
    val entries = listOf(
        "Agora" to eco.instantText(),
        "Média" to "${eco.average.num()} km/L",
        "Percurso" to "${eco.km.num(2)} km",
        "Custo por km" to (eco.perKm?.let { "R$ ${it.num(2)}" } ?: "—")
    )
    Surface(shape = RoundedCornerShape(18.dp), color = Color(0xFF103130)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (remote) "Consumo estimado · Galaxy" else "Consumo estimado", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val cols = when {
                    maxWidth.value >= 560 * LocalDensity.current.fontScale -> 4
                    maxWidth.value >= 262 * LocalDensity.current.fontScale -> 2
                    else -> 1
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    entries.chunked(cols).forEach { group ->
                        Row(Modifier.fillMaxWidth()) {
                            group.forEach { (label,value) ->
                                Column(Modifier.weight(1f)) {
                                    Text(label, style = MaterialTheme.typography.labelMedium)
                                    Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
            if (eco.km >= .1) {
                val coverage = (eco.coveredKm / eco.km).coerceIn(0.0, 1.0)
                LinearProgressIndicator(progress = { coverage.toFloat() }, modifier = Modifier.fillMaxWidth())
                Text("Consumo calculado em ${(coverage*100).num(0)}% do percurso",
                    style = MaterialTheme.typography.labelMedium)
            }
            Text(when {
                eco.price == null -> if (remote) "Informe o preço em Viagens no Galaxy." else "Informe o preço do litro em Viagens."
                eco.perKm == null -> "Custo disponível após 100 m com dados de consumo."
                else -> "${eco.liters.num(2)} L estimados · R$ ${eco.price.num(2)}/L"
            }, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun SignalSummary(health: VehicleHealth, gpsSpeedKmh: Int? = null) {
    val speedFallback = if (health.speed == null && !health.simulation && gpsSpeedKmh != null && gpsSpeedKmh >= 0) {
        gpsSpeedKmh
    } else null
    val signals = listOf("Velocidade" to health.speed, "Rotação" to health.rpm,
        "Arrefecimento" to health.temperature, "Tensão" to health.voltage)
    val availableCount = signals.count { it.second != null } + if (speedFallback != null) 1 else 0
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Instrumentos com leitura · $availableCount/4",
                fontWeight = FontWeight.SemiBold)
            signals.forEach { (name, reading) ->
                val text = when {
                    reading != null -> "${reading.source} · ${reading.ageSeconds} s"
                    name == "Velocidade" && speedFallback != null -> "GPS · $speedFallback km/h"
                    else -> "Sem dados"
                }
                val hasValue = reading != null || (name == "Velocidade" && speedFallback != null)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(text,
                        color = if (!hasValue) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

internal fun EcoSnapshot.instantText() =
    if (instant != null) "${instant.num()} km/L" else "${hourly.num()} L/h"

@Composable
internal fun EcoStrip(eco: EcoSnapshot) {
    Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFF103130), modifier = Modifier.fillMaxWidth()) {
        Text("Média ${eco.average.num()} km/L   ·   ${eco.km.num()} km   ·   ${eco.perKm?.let { "R$ ${it.num(2)}/km" } ?: "Custo pendente"}",
            Modifier.padding(10.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun ConnectionTimeline(model: ConnectionViewModel) {
    val events by model.events.collectAsStateWithLifecycle()
    val latest = events.firstOrNull()?.step ?: return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val clock = remember { java.text.SimpleDateFormat("HH:mm:ss", brazil) }
    val color = when (latest) {
        LinkStep.WIFI, LinkStep.LIVE -> MaterialTheme.colorScheme.primary
        LinkStep.KEY, LinkStep.ERROR, LinkStep.VERSION -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.tertiary
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(12.dp)) { drawCircle(color) }
                Text(latest.title,Modifier.weight(1f).padding(start = 8.dp),
                    fontWeight = FontWeight.Bold, color = color)
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Fechar" else "Histórico") }
            }
            Text(latest.help,style = MaterialTheme.typography.bodyMedium)
            if (expanded) {
                HorizontalDivider()
                events.forEach { entry ->
                    Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(clock.format(java.util.Date(entry.at)),color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelLarge)
                        Text(entry.step.title, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
