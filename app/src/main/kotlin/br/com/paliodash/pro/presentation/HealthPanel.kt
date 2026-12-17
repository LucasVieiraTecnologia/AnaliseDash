package br.com.paliodash.pro.presentation

import br.com.paliodash.pro.service.RadarUiState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.paliodash.pro.domain.HealthLevel
import br.com.paliodash.pro.domain.HealthReading
import br.com.paliodash.pro.domain.VehicleHealth
import java.util.Locale
import br.com.paliodash.pro.domain.Face
import br.com.paliodash.pro.domain.EcoSnapshot
import br.com.paliodash.pro.domain.instruments

@Composable
internal fun HealthPanel(health: VehicleHealth, mirrored: Boolean = false) {
    val accent = when (health.level) {
        HealthLevel.NORMAL -> Color(0xFF91E0D4)
        HealthLevel.ATTENTION -> Color(0xFFFFCF74)
        HealthLevel.CRITICAL -> Color(0xFFFFA29A)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (health.simulation) Text("SIMULAÇÃO", style = MaterialTheme.typography.labelLarge)
            if (mirrored) Text("Espelho Wi-Fi · Galaxy", style = MaterialTheme.typography.labelLarge)
            Text(health.level.label, color = accent, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleLarge)
            Text(health.reason, style = MaterialTheme.typography.titleMedium)
            health.coverage?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (mirrored) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    HealthMetric("Velocidade", health.speed, "km/h", Modifier.weight(1f))
                    HealthMetric("Rotação", health.rpm, "rpm", Modifier.weight(1f))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    HealthMetric("Arrefecimento", health.temperature, "°C", Modifier.weight(1f))
                    HealthMetric("Tensão", health.voltage, "V", Modifier.weight(1f))
                }
            }
            Text("Confirmados · ${health.confirmed}")
            Text("Pendentes · ${health.pending}")
            health.readiness?.let { Text("Monitores de emissões · $it") }
            Text("Pressão do óleo, freios e airbag · fora da cobertura", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun HealthMetric(label: String, reading: HealthReading?, unit: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        val pattern = if (unit == "V") "%.1f %s" else "%.0f %s"
        Text(reading?.let { String.format(Locale.forLanguageTag("pt-BR"), pattern, it.value, unit) } ?: "—",
            style = MaterialTheme.typography.headlineSmall)
        reading?.let { Text("${it.source} · há ${it.ageSeconds} s", style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
internal fun MirrorPanel(viewModel: ConnectionViewModel, obdActive: Boolean) {
    val mirror = viewModel.mirror
    val share by mirror.share.collectAsStateWithLifecycle()
    val remote by mirror.remote.collectAsStateWithLifecycle()
    val message by mirror.message.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    var ip by rememberSaveable { mutableStateOf(mirror.lastIp()) }
    var key by remember { mutableStateOf("") }
    var copyNote by remember { mutableStateOf<String?>(null) }
    val active = share != null || remote != null

    if (!active) {
        OutlinedButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(if (expanded) "Ocultar espelho Wi-Fi" else "Espelho Wi-Fi")
        }
        if (!expanded) return
    }

    Text("Conecte a central ao ponto de acesso do Galaxy ou use a mesma rede Wi-Fi. Só o Galaxy se conecta ao scanner. O espelho inclui consumo, percurso e preço do combustível.")
    share?.let {
        val grouped = it.key.chunked(4).joinToString(" ")
        Text("IP do Galaxy · ${it.address}")
        SelectionContainer { Text(grouped) }
        OutlinedButton(onClick = {
            copyNote = if (copySensitiveText(context, "Chave do espelho", grouped)) "Chave copiada." else "Não foi possível copiar."
        }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Copiar chave") }
        copyNote?.let { note -> Text(note, style = MaterialTheme.typography.bodySmall) }
    }
    if (active) {
        OutlinedButton(onClick = { copyNote = null; mirror.stop() }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Encerrar espelho")
        }
    } else {
        OutlinedButton(enabled = obdActive, onClick = { copyNote = null; mirror.startSharing() },
            modifier = Modifier.heightIn(min = 48.dp)) { Text("Compartilhar neste Galaxy") }
        OutlinedTextField(ip, { ip = it }, singleLine = true, label = { Text("IP exibido no Galaxy") },
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                autoCorrectEnabled = false, keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth())
        OutlinedTextField(key, { key = it.take(64) }, singleLine = true, label = { Text("Chave do espelho") },
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                autoCorrectEnabled = false, keyboardType = androidx.compose.ui.text.input.KeyboardType.Ascii),
            supportingText = { Text("${key.count { it.isLetterOrDigit() }}/32 caracteres · espaços são aceitos") },
            modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !obdActive && ip.isNotBlank() && key.isNotBlank(),
                onClick = { viewModel.receiveMirror(ip, key) },
                modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Receber na central")
            }
            OutlinedButton(enabled = !obdActive, onClick = {
                readClipboardText(context)?.let { key = it.take(64) }
            }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Colar chave")
            }
        }
    }
    message?.let { Text(it, color = MaterialTheme.colorScheme.tertiary) }
}

@Composable
internal fun DrivingPanel(
    health: VehicleHealth,
    connection: String,
    radar: RadarUiState,
    modifier: Modifier = Modifier,
    face: Face,
    economy: EcoSnapshot?,
    exit: () -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val compact = maxHeight < 425.dp
        val clockFits = maxWidth.value > 510 * LocalDensity.current.fontScale
        val driveHeight = (maxHeight - 192.dp).coerceIn(210.dp, 440.dp)
        val spacing = if (compact) 6.dp else 12.dp
        val data = health.instruments(radar.gpsSpeedKmh)
        val moving = !health.simulation && (data.speed ?: 0) > 0
        val alertBanner = health.level == HealthLevel.CRITICAL || health.level == HealthLevel.ATTENTION
        Column(Modifier.fillMaxSize().padding(spacing),
            verticalArrangement = Arrangement.spacedBy(spacing)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (health.simulation) "SIMULAÇÃO" else connection, Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (face == Face.ECO && economy != null) Text(economy.instantText(), Modifier.padding(end = 10.dp),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (clockFits) androidx.compose.ui.viewinterop.AndroidView(
                    factory = { context -> android.widget.TextClock(context).apply {
                        format12Hour = "HH:mm"
                        format24Hour = "HH:mm"
                        setTextColor(android.graphics.Color.WHITE)
                        textSize = 18f
                    } }, modifier = Modifier.padding(end = 14.dp)
                )
                OutlinedButton(onClick = exit, enabled = !moving, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (moving) "Pare p/ sair" else "Sair")
                }
            }
            if (alertBanner) {
                androidx.compose.material3.Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                    color = if (health.level == HealthLevel.CRITICAL) Color(0xFF4A151B) else Color(0xFF3B2B10),
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { HealthLine(health) }
                }
            } else {
                HealthLine(health)
            }
            RadarBanner(radar, compact = true)
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(spacing)) {
                InstrumentsPanel(data, true, compact, driveHeight, face)
                if (face == Face.ECO && economy != null) EcoStrip(economy)
            }

        }
    }
}

@Composable
internal fun HealthLine(health: VehicleHealth) {
    val warning = health.level == HealthLevel.ATTENTION || health.level == HealthLevel.CRITICAL
    val message = when {
        warning -> health.level.label + " · " + health.reason
        health.level == HealthLevel.LIMITED -> health.coverage ?: health.reason
        else -> health.reason
    }
    Text(message, color = when (health.level) {
        HealthLevel.CRITICAL -> Color(0xFFFF9587)
        HealthLevel.ATTENTION -> Color(0xFFFFCA72)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }, style = MaterialTheme.typography.bodyMedium, fontWeight = if (warning) FontWeight.Bold else FontWeight.Normal)
}

internal fun copySensitiveText(context: android.content.Context, label: String, text: String): Boolean {
    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java) ?: return false
    val clip = android.content.ClipData.newPlainText(label, text)
    if (android.os.Build.VERSION.SDK_INT >= 33) {
        clip.description.extras = android.os.PersistableBundle().apply {
            putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    clipboard.setPrimaryClip(clip)
    return true
}

internal fun readClipboardText(context: android.content.Context): String? {
    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java) ?: return null
    val item = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return null
    return item.coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
}
