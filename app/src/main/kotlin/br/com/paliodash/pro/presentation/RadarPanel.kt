package br.com.paliodash.pro.presentation

import br.com.paliodash.pro.service.RadarCorner
import br.com.paliodash.pro.service.RadarStatus
import br.com.paliodash.pro.service.RadarUiState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.paliodash.pro.data.mirror.HealthMirror
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import br.com.paliodash.pro.domain.RadarApproach

@Composable
internal fun RadarPanel(
    state: RadarUiState,
    onEnable: (Boolean) -> Unit,
    onVoice: (Boolean) -> Unit,
    onSettings: () -> Unit,
    onSource: () -> Unit,
    onDrive: () -> Unit,
    overlaySupported: Boolean,
    onOverlayToggle: () -> Unit,
    onCornerChange: (RadarCorner) -> Unit,
    mirror: HealthMirror,
    onShare: () -> Unit,
    onReceive: (String, String) -> Unit,
) {
    Text("Radares de BH", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    Text("Alertas por GPS para radares fixos, semáforos, faixas exclusivas e conversões fiscalizadas.")
    RadarWifiControl(state, mirror, onShare, onReceive)
    RadarOverlayControl(state, overlaySupported, onOverlayToggle, onCornerChange)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Monitoramento por GPS", style = MaterialTheme.typography.titleMedium)
                    Text(if (state.galaxyGps) "Fonte · Galaxy via Wi-Fi" else "Fonte · GPS deste aparelho", style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = state.enabled,
                    onCheckedChange = onEnable,
                    modifier = Modifier.semantics { contentDescription = "Monitoramento por GPS" },
                )
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Aviso por voz", modifier = Modifier.weight(1f))
                Switch(
                    checked = state.voice && !state.galaxyGps,
                    enabled = !state.galaxyGps,
                    onCheckedChange = onVoice,
                    modifier = Modifier.semantics { contentDescription = "Aviso por voz" },
                )
            }
            if (state.galaxyGps) Text("Configure o aviso por voz no Galaxy.", style = MaterialTheme.typography.bodySmall)
            if (!state.galaxyGps && state.enabled && state.voice && state.voiceAvailable == false) {
                Text("Instale uma voz offline em português do Brasil nas configurações de saída de texto para voz.",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (state.enabled) RadarBanner(state, compact = false)
            if (state.enabled && !state.galaxyGps &&
                state.status in listOf(RadarStatus.SEARCHING, RadarStatus.GPS_IMPRECISE)) {
                Text("Teste em local aberto e confira se a localização precisa está liberada neste aparelho.",
                    style = MaterialTheme.typography.bodySmall)
            }
            if (state.enabled && !state.galaxyGps && state.status in listOf(RadarStatus.NO_PERMISSION, RadarStatus.GPS_OFF)) {
                OutlinedButton(onClick = onSettings, modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)) {
                    Text(if (state.status == RadarStatus.GPS_OFF) "Abrir configurações de localização" else "Abrir permissões do app")
                }
            }
        }
    }
    if (state.enabled && state.status in listOf(RadarStatus.SEARCHING, RadarStatus.ACTIVE)) {
        Button(onClick = onDrive, modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp)) {
            Text("Abrir modo condução")
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Base da PBH / BHTrans", style = MaterialTheme.typography.titleMedium)
            if (state.count != null) {
                Text("${state.count} registros de fiscalização · ${state.published}", style = MaterialTheme.typography.bodyMedium)
            }
            Text("A distância é aproximada. Observe a sinalização da via.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onSource) { Text("Consultar fonte oficial") }
        }
    }
}

@Composable
private fun RadarWifiControl(
    state: RadarUiState,
    mirror: HealthMirror,
    onShare: () -> Unit,
    onReceive: (String, String) -> Unit,
) {
    val share by mirror.share.collectAsStateWithLifecycle()
    val receiving by mirror.receiving.collectAsStateWithLifecycle()
    val message by mirror.message.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var address by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(mirror.lastIp()) }
    var key by remember { mutableStateOf("") }
    var copyNote by remember { mutableStateOf<String?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Radar via Wi-Fi", style = MaterialTheme.typography.titleMedium)
            if (!expanded && !receiving && !state.sharingGps) {
                OutlinedButton(onClick = { expanded = true }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                    Text("Usar o GPS do Galaxy")
                }
            } else {
                Text("Conecte os dois aparelhos à mesma rede. O Galaxy envia velocidade e alertas; a voz toca nele.",
                    style = MaterialTheme.typography.bodySmall)
                if (receiving) {
                    val status = when (state.status) {
                        RadarStatus.ACTIVE -> "Recebendo alertas do Galaxy"
                        RadarStatus.SEARCHING, RadarStatus.GALAXY_LINK -> "Conectando ao Galaxy pela rede Wi-Fi"
                        RadarStatus.GPS_OFF -> "Ligue a localização no Galaxy"
                        RadarStatus.NO_PERMISSION -> "Permita a localização precisa no Galaxy"
                        else -> state.status.label
                    }
                    Text(status)
                    OutlinedButton(onClick = mirror::stop, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                        Text("Parar de receber")
                    }
                } else if (state.sharingGps) {
                    Text(state.status.label)
                    val pairing = share
                    if (pairing == null) Text("Abrindo compartilhamento…") else {
                        val grouped = pairing.key.chunked(4).joinToString(" ")
                        SelectionContainer {
                            Column {
                                Text("IP · ${pairing.address}")
                                Text("Chave · $grouped")
                            }
                        }
                        OutlinedButton(onClick = {
                            copyNote = if (copySensitiveText(context, "Chave do radar", grouped)) "Chave copiada." else "Não foi possível copiar."
                        }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) { Text("Copiar chave") }
                        copyNote?.let { note -> Text(note, style = MaterialTheme.typography.bodySmall) }
                    }
                    OutlinedButton(onClick = { copyNote = null; onShare() }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                        Text("Parar de compartilhar")
                    }
                } else {
                    OutlinedButton(onClick = { copyNote = null; onShare() }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                        Text("Compartilhar do Galaxy")
                    }
                    OutlinedTextField(address, { address = it }, singleLine = true, label = { Text("IP do Galaxy") },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            autoCorrectEnabled = false, keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(key, { key = it.take(64) }, singleLine = true, label = { Text("Chave de 32 caracteres") },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            autoCorrectEnabled = false, keyboardType = androidx.compose.ui.text.input.KeyboardType.Ascii),
                        supportingText = { Text("${key.count { it.isLetterOrDigit() }}/32 caracteres · espaços são aceitos") },
                        modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onReceive(address, key) }, enabled = address.isNotBlank() && key.isNotBlank(),
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                            Text("Receber na central")
                        }
                        OutlinedButton(onClick = {
                            readClipboardText(context)?.let { key = it.take(64) }
                        }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                            Text("Colar chave")
                        }
                    }
                }
                message?.let { Text(it, color = MaterialTheme.colorScheme.tertiary) }
            }
        }
    }
}

@Composable
private fun RadarOverlayControl(
    state: RadarUiState,
    supported: Boolean,
    onToggle: () -> Unit,
    onCornerChange: (RadarCorner) -> Unit,
) {
    var choosingCorner by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Painel flutuante", style = MaterialTheme.typography.titleMedium)
            Text(
                when {
                    !supported -> "Disponível em centrais com Android 8 ou superior."
                    state.overlayActive -> "Ativo. Abra o Waze ou outro app para ver o painel no canto escolhido."
                    else -> "Mostra a velocidade e os alertas de radar enquanto você usa outros apps."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (supported) {
                Box {
                    OutlinedButton(onClick = { choosingCorner = true }) {
                        Text("Posição · ${state.overlayCorner.label}")
                    }
                    DropdownMenu(expanded = choosingCorner, onDismissRequest = { choosingCorner = false }) {
                        for (corner in RadarCorner.entries) {
                            DropdownMenuItem(text = { Text(corner.label) }, onClick = {
                                onCornerChange(corner)
                                choosingCorner = false
                            })
                        }
                    }
                }
                Button(onClick = onToggle, modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)) {
                    Text(if (state.overlayActive) "Desligar painel flutuante" else "Ativar painel flutuante")
                }
            }
            state.overlayMessage?.let {
                Text(it, color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
internal fun RadarBanner(state: RadarUiState, compact: Boolean, modifier: Modifier = Modifier) {
    if (!state.enabled) return
    val approach = state.approach
    val color = when {
        approach?.overLimit == true -> Color(0xFFFFA29A)
        approach != null -> Color(0xFFFFCF74)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = if (compact) 6.dp else 9.dp)) {
            if (approach == null) {
                Text(state.status.label, color = color, style = MaterialTheme.typography.labelMedium)
            } else {
                Text(
                    radarTitle(approach), color = color, style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    approach.point.address, style = MaterialTheme.typography.bodySmall,
                    maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis,
                )
                if (!compact) approach.point.direction?.let {
                    Text("Sentido cadastrado: $it", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private fun radarTitle(approach: RadarApproach): String {
    val limit = approach.point.limitKmh?.let { " · $it km/h" }.orEmpty()
    return "${approach.point.type.label} · ${approach.distanceMeters} m$limit"
}
