package br.com.paliodash.pro.presentation

import android.Manifest
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import br.com.paliodash.pro.domain.Face
import br.com.paliodash.pro.domain.HealthLevel
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Surface
import br.com.paliodash.pro.domain.instruments
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.withResumed
import br.com.paliodash.pro.PalioDashApp
import br.com.paliodash.pro.R
import br.com.paliodash.pro.service.RadarMonitor
import br.com.paliodash.pro.service.RadarOverlayService
import br.com.paliodash.pro.service.RadarShareService
import br.com.paliodash.pro.service.RadarStatus
import br.com.paliodash.pro.data.bluetooth.AdapterCandidate
import br.com.paliodash.pro.data.bluetooth.hasPermission
import br.com.paliodash.pro.data.radar.RadarCatalog
import br.com.paliodash.pro.domain.MonitorState
import br.com.paliodash.pro.domain.ObdProtocolMode
import androidx.compose.ui.graphics.Color as ComposeColor
import br.com.paliodash.pro.domain.Stage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private var monitor: ConnectionViewModel? = null
    private val openRadars = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        receiveRadarIntent(intent)
        val radar = (application as PalioDashApp).radar
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        val hasBle = packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        val hasClassic = packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH)
        setContent {
            val connection = viewModel<ConnectionViewModel>()
            monitor = connection
            MaterialTheme(colorScheme = darkColorScheme(
                primary = ComposeColor(0xFF50F2C2),
                onPrimary = ComposeColor(0xFF143631),
                background = ComposeColor(0xFF070F19),
                surface = ComposeColor(0xFF0E1B29),
                surfaceContainer = ComposeColor(0xFF152537),
                outlineVariant = ComposeColor(0xFF344C60),
                surfaceContainerLow = ComposeColor(0xFF101F2E),
                surfaceContainerHigh = ComposeColor(0xFF1B3042),
                surfaceContainerHighest = ComposeColor(0xFF192B3D),
                onSurfaceVariant = ComposeColor(0xFFB4C8DA),
                onSurface = ComposeColor(0xFFF3F9FF),
                onBackground = ComposeColor(0xFFF3F9FF),
                secondary = ComposeColor(0xFF77C5FF),
                tertiary = ComposeColor(0xFFFFCA72),
                primaryContainer = ComposeColor(0xFF103D39),
                onPrimaryContainer = ComposeColor(0xFF9EFFE3),
            )) {
                val openRadarTab by openRadars.collectAsStateWithLifecycle()
                ConnectionScreen(connection, radar, hasBle, hasClassic, openRadarTab) { openRadars.value = false }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveRadarIntent(intent)
    }

    private fun receiveRadarIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(OPEN_RADARS, false) == true) {
            intent.removeExtra(OPEN_RADARS)
            openRadars.value = true
        }
    }

    override fun onStop() {
        monitor?.stopScan()
        super.onStop()
    }

    companion object {
        internal const val OPEN_RADARS = "br.com.paliodash.pro.OPEN_RADARS"
    }
}

private enum class BluetoothAction { SCAN, PAIRED, CONNECT }
private enum class Destination(val label: String) { DASHBOARD("Painel"), SCANNER("Scanner"), RADAR("Radares"), TRIPS("Viagens"), DIAGNOSIS("Diagnóstico") }

@Composable
private fun ConnectionScreen(
    viewModel: ConnectionViewModel,
    radarModel: RadarMonitor,
    hasBle: Boolean,
    hasClassic: Boolean,
    openRadarTab: Boolean,
    onRadarTabOpened: () -> Unit,
) {
    val radar by radarModel.state.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val status by remember(viewModel) {
        viewModel.state.map { it.copy(telemetry = br.com.paliodash.pro.domain.Telemetry(), activeCodes = null) }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(viewModel.state.value)
    val health by remember(viewModel) { viewModel.computer.state.map { it.health }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(viewModel.computer.state.value.health)
    val remoteHealth by viewModel.mirror.remote.collectAsStateWithLifecycle()
    val remoteLink by viewModel.mirror.link.collectAsStateWithLifecycle()
    val sessionTitle = remoteLink?.title ?: connectionLabel(status.stage, false)
    val visibleHealth = remoteHealth ?: when {
        status.stage == Stage.SIMULATION && !health.simulation ->
            br.com.paliodash.pro.domain.VehicleHealth(simulation = true, reason = "Iniciando simulação")
        status.stage != Stage.SIMULATION && health.simulation ->
            br.com.paliodash.pro.domain.VehicleHealth(reason = "Aguardando dados do veículo")
        status.stage != Stage.LIVE && status.stage != Stage.SIMULATION ->
            br.com.paliodash.pro.domain.VehicleHealth(reason = connectionLabel(status.stage, false))
        else -> health
    }
    val discovered by viewModel.discovery.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var driving by rememberSaveable { mutableStateOf(false) }
    var destination by rememberSaveable { mutableStateOf(Destination.DASHBOARD) }
    var expandMirror by rememberSaveable { mutableStateOf(false) }
    var pendingAction by rememberSaveable { mutableStateOf<BluetoothAction?>(null) }
    val radarMirror = (context.applicationContext as PalioDashApp).radarMirror
    var requestingGpsForOverlay by rememberSaveable { mutableStateOf(false) }
    var requestingGpsForShare by rememberSaveable { mutableStateOf(false) }
    var continueShareSetup by rememberSaveable { mutableStateOf(false) }
    var continueOverlaySetup by rememberSaveable { mutableStateOf(false) }
    var notificationAllowed by remember { mutableStateOf(false) }

    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            notificationAllowed = Build.VERSION.SDK_INT < 33 || context.hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun launchAction(action: BluetoothAction) {
        if (settings.simulation) viewModel.simulate(false)
        when (action) {
            BluetoothAction.SCAN -> viewModel.scanBle()
            BluetoothAction.PAIRED -> viewModel.listPaired()
            BluetoothAction.CONNECT -> viewModel.connect()
        }
    }

    fun permissions(action: BluetoothAction) =
        if (action == BluetoothAction.SCAN) viewModel.bluetooth.discoveryPermissions else viewModel.bluetooth.connectPermissions

    val bluetoothPermissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val action = pendingAction
        pendingAction = null
        if (action != null) {
            if (permissions(action).all { context.hasPermission(it) }) launchAction(action)
            else viewModel.report("Permissão negada. Em Permissões do app, libere ${if (Build.VERSION.SDK_INT >= 31) "Dispositivos próximos" else "Localização"}.")
        }
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationAllowed = granted
    }

    val gpsPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (requestingGpsForShare) {
            if (radarModel.hasPreciseLocation()) continueShareSetup = true
            else radarModel.showOverlayMessage("Permita a localização precisa para compartilhar o radar.")
        } else if (!requestingGpsForOverlay) {
            radarModel.setEnabled(true)
        } else if (radar.galaxyGps || radarModel.hasPreciseLocation()) {
            continueOverlaySetup = true
        } else {
            radarModel.showOverlayMessage("Permita a localização precisa para abrir o painel.")
        }
        requestingGpsForOverlay = false
        requestingGpsForShare = false
    }
    val overlayPermission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Settings.canDrawOverlays(context)) continueOverlaySetup = true
        else radarModel.showOverlayMessage("Permita que o Dado Inteligente Dash apareça sobre outros apps.")
    }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { radarModel.whileAppVisible() }
    }
    LaunchedEffect(openRadarTab) {
        if (openRadarTab) {
            if (destination == Destination.SCANNER) viewModel.stopScan()
            driving = false
            destination = Destination.RADAR
            onRadarTabOpened()
        }
    }
    LaunchedEffect(lifecycle, continueOverlaySetup) {
        if (!continueOverlaySetup) return@LaunchedEffect
        lifecycle.lifecycle.withResumed {
            continueOverlaySetup = false
            if (!Settings.canDrawOverlays(context)) {
                val permissionScreen = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                runCatching { overlayPermission.launch(permissionScreen) }.onFailure {
                    radarModel.showOverlayMessage("A central não disponibilizou a configuração de sobreposição.")
                }
            } else {
                radarModel.setEnabled(true)
                radarModel.showOverlayMessage(RadarOverlayService.start(context))
            }
        }
    }

    LaunchedEffect(lifecycle, continueShareSetup) {
        if (!continueShareSetup) return@LaunchedEffect
        lifecycle.lifecycle.withResumed {
            continueShareSetup = false
            radarModel.showOverlayMessage(RadarShareService.start(context))
        }
    }

    fun shareRadar() {
        if (radar.sharingGps) {
            RadarShareService.stop(context)
        } else if (radarModel.hasPreciseLocation()) {
            continueShareSetup = true
        } else {
            requestingGpsForOverlay = false
            requestingGpsForShare = true
            gpsPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    fun requestPreciseLocation(forOverlay: Boolean) {
        requestingGpsForShare = false
        requestingGpsForOverlay = forOverlay
        gpsPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    fun toggleRadar(enabled: Boolean) {
        if (enabled && !radar.galaxyGps && !radarModel.hasPreciseLocation()) requestPreciseLocation(forOverlay = false)
        else radarModel.setEnabled(enabled)
    }

    fun toggleOverlay() {
        radarModel.showOverlayMessage(null)
        if (radar.overlayActive) {
            RadarOverlayService.stop(context)
        } else if (radar.galaxyGps || radarModel.hasPreciseLocation()) {
            continueOverlaySetup = true
        } else {
            requestPreciseLocation(forOverlay = true)
        }
    }

    fun withPermission(action: BluetoothAction) {
        val missing = permissions(action).filterNot { context.hasPermission(it) }.toTypedArray()
        if (missing.isEmpty()) launchAction(action)
        else {
            pendingAction = action
            bluetoothPermissions.launch(missing)
        }
    }

    val preferences = remember(context) { context.getSharedPreferences("display", 0) }
    var face by remember { mutableStateOf(Face.load(preferences.getString("face", null))) }
    val instrumentData = visibleHealth.instruments(radar.gpsSpeedKmh)
    val vehicleId by viewModel.computer.selectedId.collectAsStateWithLifecycle()
    val source = when {
        remoteHealth != null -> "Wi-Fi-$remoteLink"
        status.stage == Stage.SIMULATION -> "demo-$vehicleId"
        status.stage == Stage.LIVE -> "obd-$vehicleId"
        else -> null
    }
    val history = rememberHistory(instrumentData, source)
    val economy = visibleHealth.eco
    var graphs by rememberSaveable { mutableStateOf(false) }

    if (driving) {
        val isMoving = !visibleHealth.simulation && (visibleHealth.instruments(radar.gpsSpeedKmh).speed ?: 0) > 0
        BackHandler { if (!isMoving) driving = false }
        val view = LocalView.current
        DisposableEffect(view) {
            val original = view.keepScreenOn
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = original }
        }
        val connection = if (radar.enabled && status.stage !in listOf(Stage.LIVE, Stage.SIMULATION) && remoteHealth == null) {
            if (radar.galaxyGps) "Radar BH · GPS do Galaxy" else "Radar BH · GPS do aparelho"
        } else {
            sessionTitle
        }
        Scaffold { insets ->
            DrivingPanel(visibleHealth, connection, radar, Modifier.padding(insets), face, economy) { driving = false }
        }
        return
    }

    fun navigate(tab: Destination) {
        if (destination == Destination.SCANNER && tab != destination) {
            viewModel.stopScan()
            expandMirror = false
        }
        destination = tab
    }
    BackHandler(enabled = destination != Destination.DASHBOARD) { navigate(Destination.DASHBOARD) }
    Scaffold { insets ->
        DashboardShell(Modifier.fillMaxSize().padding(insets), destination, ::navigate) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.mipmap.paliodash_logo), null, Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)))
                Column(Modifier.padding(start = 8.dp).weight(1.2f)) {
                    Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                    Text(if (visibleHealth.simulation) "SIMULAÇÃO" else stringResource(R.string.app_signature), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
                Box(Modifier.weight(1f)) { VehicleSelector(viewModel, status.stage) }
            }
            if (destination != Destination.RADAR && (radar.approach != null || destination == Destination.DASHBOARD)) {
                RadarBanner(radar, compact = true, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            if (visibleHealth.level == HealthLevel.CRITICAL || visibleHealth.level == HealthLevel.ATTENTION) {
                Box(Modifier.fillMaxWidth().background(ComposeColor(0xFF381F23)).padding(10.dp)) { HealthLine(visibleHealth) }
            }
            key(destination) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (destination) {
                        Destination.DASHBOARD -> {
                            val canDrive = remoteHealth != null || status.stage == Stage.LIVE || status.stage == Stage.SIMULATION
                            val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 420
                            if (!canDrive && status.stage != Stage.IDLE) ConnectionStatus(status)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(sessionTitle, Modifier.weight(1f),
                                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                Button(
                                    onClick = {
                                        when {
                                            canDrive -> driving = true
                                            settings.target != null && !status.realSessionActive -> {
                                                destination = Destination.SCANNER
                                                withPermission(BluetoothAction.CONNECT)
                                            }
                                            else -> destination = Destination.SCANNER
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) {
                                    Text(when {
                                        canDrive -> "Modo condução"
                                        status.realSessionActive -> "Ver conexão"
                                        status.stage == Stage.ERROR && settings.target != null -> "Tentar novamente"
                                        else -> "Conectar scanner"
                                    })
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    expandMirror = true
                                    destination = Destination.SCANNER
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) {
                                Text("Enviar p/ Carro (CarPlay / Multimídia)")
                            }
                            if (canDrive && visibleHealth.level !in listOf(HealthLevel.CRITICAL, HealthLevel.ATTENTION)) HealthLine(visibleHealth)
                            InstrumentsPanel(instrumentData, false, compact, face = face)
                            if ((status.stage == Stage.LIVE || remoteHealth != null) && !visibleHealth.simulation && instrumentData.speed == null && !radar.enabled) {
                                OutlinedButton(
                                    onClick = { toggleRadar(true) },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                ) {
                                    Text("Ativar velocímetro por GPS")
                                }
                            }
                            StylePicker(face) { selected ->
                                face = selected
                                preferences.edit().putString("face", selected.name).apply()
                            }
                            if (face == Face.ECO) {
                                if (economy != null) EconomyPanel(economy, remoteHealth != null)
                                else Text(if (remoteHealth != null) "Aguardando consumo. Confira o perfil do carro e a versão do app no Galaxy."
                                    else if (canDrive) "Aguardando confirmação do perfil e dados de consumo."
                                    else "Conecte o scanner ou use o simulador para acompanhar o consumo.")
                            }
                            if (canDrive) {
                                androidx.compose.material3.FilledTonalButton(onClick = { graphs = !graphs }, modifier = actionModifier()) {
                                    Text(if (graphs) "Fechar gráficos" else "Gráficos ao vivo · 60 s")
                                }
                                if (graphs) TrendCard(history.value, visibleHealth)
                            }
                            var details by rememberSaveable { mutableStateOf(false) }
                            if (canDrive) {
                                OutlinedButton(onClick = { details = !details }, modifier = actionModifier()) {
                                    Text(if (details) "Ocultar detalhes" else if (remoteHealth != null) "Saúde do veículo" else "Saúde, sensores e viagem")
                                }
                                if (details) HealthPanel(visibleHealth, mirrored = remoteHealth != null)
                            }
                            if (remoteHealth == null) {
                                if (canDrive && details) {
                                    val live by viewModel.state.collectAsStateWithLifecycle()
                                    Dashboard(live, rememberElapsedMillis(), viewModel)
                                }
                                if (!status.realSessionActive) Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        SettingToggle("Modo simulador", settings.simulation, viewModel::simulate)
                                        if (settings.simulation) {
                                            SettingToggle("Simular superaquecimento", settings.simulatedOverheat, viewModel::simulateOverheat)
                                            SettingToggle("Simular perda de temperatura", settings.simulatedSignalLoss, viewModel::simulateSignalLoss)
                                            SettingToggle("Simular código registrado", settings.simulatedDtc, viewModel::simulateDtc)
                                        }
                                    }
                                }
                                if (canDrive && details) {
                                    TripPanel(viewModel.computer, withSettings = false)
                                }
                            }
                        }
                        Destination.SCANNER -> {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("Scanner OBD", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                Text("Somente leitura", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            }
                            ConnectionTimeline(viewModel)
                            if (remoteHealth == null) ConnectionStatus(status, discovered.searching)
                            else MirrorPanel(viewModel, false, forceExpanded = expandMirror)
                            val elmTrace by viewModel.elmTrace.collectAsStateWithLifecycle()
                            if (remoteHealth == null && elmTrace.isNotEmpty()) {
                                var showTrace by rememberSaveable { mutableStateOf(false) }
                                var traceCopied by remember { mutableStateOf(false) }
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                "Diagnóstico do scanner (${elmTrace.size})",
                                                Modifier.weight(1f),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                            )
                                            androidx.compose.material3.TextButton(onClick = { showTrace = !showTrace }) {
                                                Text(if (showTrace) "Ocultar" else "Ver log ELM")
                                            }
                                        }
                                        if (showTrace) {
                                            androidx.compose.foundation.text.selection.SelectionContainer {
                                                Text(
                                                    elmTrace.joinToString("\n"),
                                                    fontFamily = FontFamily.Monospace,
                                                    style = MaterialTheme.typography.bodySmall,
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    traceCopied = copySensitiveText(context, "Log ELM", elmTrace.joinToString("\n"))
                                                },
                                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                            ) {
                                                Text(if (traceCopied) "Log copiado!" else "Copiar log ELM")
                                            }
                                        }
                                    }
                                }
                            }
                            if (status.stage == Stage.LIVE || remoteHealth != null) {
                                SignalSummary(visibleHealth, radar.gpsSpeedKmh)
                                if (!visibleHealth.simulation && instrumentData.speed == null && !radar.enabled) {
                                    OutlinedButton(
                                        onClick = { toggleRadar(true) },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                    ) {
                                        Text("Ativar velocímetro por GPS")
                                    }
                                }
                                Button(onClick = { navigate(Destination.DASHBOARD) }, modifier = actionModifier()) {
                                    Text("Voltar ao painel")
                                }
                            }
                            if (discovered.searching) {
                                OutlinedButton(onClick = viewModel::stopScan, modifier = actionModifier()) { Text("Parar busca") }
                            }
                            discovered.message?.let { message ->
                                Text(message, color = MaterialTheme.colorScheme.tertiary)
                                if (message.contains("permiss", ignoreCase = true)) {
                                    OutlinedButton(onClick = {
                                        runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }
                                                .onFailure { viewModel.report("Abra as permissões do Dado Inteligente Dash nos ajustes do Android.") }
                                    }, modifier = actionModifier()) { Text("Abrir permissões") }
                                }
                                if (message.contains("Ligue o Bluetooth", ignoreCase = true)) {
                                    OutlinedButton(onClick = {
                                        runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                                            .onFailure { viewModel.report("Abra as configurações de Bluetooth do aparelho.") }
                                    }, modifier = actionModifier()) { Text("Abrir Bluetooth") }
                                }
                            }

                            val selected = settings.target
                            if (status.realSessionActive) {
                                Button(onClick = viewModel::disconnect, modifier = actionModifier()) { Text("Desconectar scanner") }
                            } else if (remoteHealth == null) {
                                if (settings.simulation) Text("Buscar ou conectar um scanner encerra a demonstração.")
                                if (selected != null) {
                                    Text("Adaptador selecionado · ${selected.label}", style = MaterialTheme.typography.titleMedium)
                                    Button(onClick = { withPermission(BluetoothAction.CONNECT) }, modifier = actionModifier()) {
                                        Text(if (status.stage == Stage.ERROR) "Tentar novamente" else "Conectar scanner")
                                    }
                                }
                                val scanLabel = if (discovered.searching) "Buscando adaptadores…" else "Buscar scanner Bluetooth (BLE)"
                                if (!hasBle && hasClassic) {
                                    Text("Bluetooth LE não declarado pela central. Experimente os pareados ou o espelho Wi-Fi.")
                                }
                                if (selected == null) {
                                    Button(onClick = { withPermission(BluetoothAction.SCAN) }, enabled = !discovered.searching,
                                        modifier = actionModifier()) { Text(scanLabel) }
                                } else {
                                    OutlinedButton(onClick = { withPermission(BluetoothAction.SCAN) }, enabled = !discovered.searching,
                                        modifier = actionModifier()) { Text(scanLabel) }
                                }
                                AdapterList("Escolha seu scanner", discovered.ble, selected?.bleAddress) {
                                    viewModel.selectBle(it)
                                    withPermission(BluetoothAction.CONNECT)
                                }
                                OutlinedButton(onClick = { withPermission(BluetoothAction.PAIRED) }, modifier = actionModifier()) {
                                    Text("Listar scanners clássicos pareados (Android-Vlink)")
                                }
                                AdapterList("Bluetooth Clássico (SPP)", discovered.classic, selected?.classicAddress, viewModel::selectClassic)
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("Protocolo OBD-II", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                        Text(
                                            "No Palio Fire 2010 o app já testa KWP2000 rápido primeiro em Automático. Se precisar, fixe um protocolo:",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                        ObdProtocolMode.entries.chunked(2).forEach { pair ->
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                pair.forEach { mode ->
                                                    val active = settings.protocolMode == mode
                                                    OutlinedButton(
                                                        onClick = { viewModel.setProtocolMode(mode) },
                                                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                                    ) {
                                                        Text(
                                                            if (active) "✓ ${mode.label}" else mode.label,
                                                            style = MaterialTheme.typography.labelSmall,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                var advanced by rememberSaveable { mutableStateOf(!hasBle && hasClassic) }
                                OutlinedButton(onClick = { advanced = !advanced }, modifier = actionModifier()) {
                                    Text(if (advanced) "Ocultar opções de Bluetooth" else "Mais opções de Bluetooth")
                                }
                                if (advanced) {
                                    Text("Android ${Build.VERSION.RELEASE} · BLE ${if (hasBle) "disponível" else "não declarado"} · " +
                                        "Clássico ${if (hasClassic) "disponível" else "não declarado"}")
                                    OutlinedButton(onClick = {
                                        runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                                            .onFailure { viewModel.report("Abra as configurações de Bluetooth do aparelho.") }
                                    }, modifier = actionModifier()) { Text("Abrir configurações de Bluetooth") }
                                    OutlinedButton(onClick = {
                                        runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }
                                                .onFailure { viewModel.report("Abra as permissões do Dado Inteligente Dash nos ajustes do Android.") }
                                    }, modifier = actionModifier()) { Text("Permissões do app") }
                                    if (selected != null) {
                                        OutlinedButton(onClick = viewModel::resetSelection, modifier = actionModifier()) { Text("Limpar seleção") }
                                    }
                                }
                            }
                            if (remoteHealth == null) MirrorPanel(viewModel, status.realSessionActive, forceExpanded = expandMirror)
                            if (remoteHealth != null || status.stage == Stage.LIVE) {
                                HealthPanel(visibleHealth, mirrored = remoteHealth != null)
                            }
                            if (status.realSessionActive && Build.VERSION.SDK_INT >= 33 && !notificationAllowed) {
                                OutlinedButton(onClick = { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) },
                                    modifier = actionModifier()) { Text("Permitir notificação da conexão") }
                            }
                        }
                        Destination.RADAR -> RadarPanel(
                            state = radar,
                            onEnable = ::toggleRadar,
                            onVoice = radarModel::setVoice,
                            onSettings = {
                                val intent = if (radar.status == RadarStatus.GPS_OFF) {
                                    Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                                } else {
                                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                                }
                                runCatching { context.startActivity(intent) }
                            },
                            onSource = {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RadarCatalog.SOURCE_URL))) }
                            },
                            onDrive = { driving = true },
                            overlaySupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O,
                            onOverlayToggle = ::toggleOverlay,
                            onCornerChange = radarModel::setOverlayCorner,
                            mirror = radarMirror,
                            onShare = ::shareRadar,
                            onReceive = { ip, key ->
                                radarModel.showOverlayMessage(null)
                                if (radarMirror.startReceiving(ip, key)) radarModel.setEnabled(true)
                            },
                        )
                        Destination.TRIPS -> {
                            val id by viewModel.computer.selectedId.collectAsStateWithLifecycle()
                            key(id) {
                                if (remoteHealth != null) {
                                    Text("Viagem no Galaxy", style = MaterialTheme.typography.titleLarge)
                                    if (economy != null) EconomyPanel(economy, true)
                                    else Text("Aguardando dados de consumo do Galaxy.")
                                    RoutePlanner(-1, economy?.price ?: 0.0, economy?.average, visibleHealth.simulation)
                                    Text("Histórico e manutenção deste aparelho", style = MaterialTheme.typography.titleMedium)
                                }
                                TripPanel(viewModel.computer, localOnly = remoteHealth != null)
                            }
                        }
                        Destination.DIAGNOSIS -> DiagnosisPanel(viewModel, status.stage)
                    }
                }
            }
        }
    }
}

private fun actionModifier() = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp)

@Composable
private fun SettingToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun AdapterList(
    title: String,
    devices: List<AdapterCandidate>,
    selectedAddress: String?,
    select: (AdapterCandidate) -> Unit,
) {
    if (devices.isEmpty()) return
    Card(Modifier.fillMaxWidth()) {
        Column {
            Text(title, Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
            var expanded by rememberSaveable { mutableStateOf(false) }
            val preferred = devices.filter { it.looksLikeObd || it.address == selectedAddress }
            val shown = if (expanded) devices else preferred.ifEmpty { devices.take(5) }
            if (devices.size > shown.size || expanded) {
                OutlinedButton(onClick = { expanded = !expanded }, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text(if (expanded) "Resumir lista" else "Ver todos (${devices.size})")
                }
            }
            shown.forEach { item ->
                HorizontalDivider()
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .clickable(onClickLabel = "Selecionar ${item.name}") { select(item) }
                        .defaultMinSize(minHeight = 56.dp)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(item.name, style = MaterialTheme.typography.titleSmall,
                        color = if (item.looksLikeObd) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    val signal = item.rssi?.let { " · $it dBm" }.orEmpty()
                    val selected = if (item.address == selectedAddress) " · Selecionado" else ""
                    Text(item.address + signal + selected)
                }
            }
        }
    }
}

private fun connectionLabel(stage: Stage, mirrored: Boolean): String {
    if (mirrored) return "Wi-Fi via Galaxy"
    return when (stage) {
        Stage.IDLE -> "Scanner desconectado"
        Stage.CONNECTING -> "Conectando por Bluetooth"
        Stage.NEGOTIATING -> "Aguardando resposta da ECU"
        Stage.LIVE -> "OBD conectado"
        Stage.RETRY -> "Reconectando o scanner"
        Stage.SIMULATION -> "Simulação"
        Stage.ERROR -> "Conexão encerrada"
    }
}

@Composable
private fun ConnectionStatus(state: MonitorState, searching: Boolean = false, mirrored: Boolean = false) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                if (searching) "Buscando adaptadores Bluetooth" else connectionLabel(state.stage, mirrored),
                style = MaterialTheme.typography.titleMedium,
                color = if (!mirrored && state.stage == Stage.ERROR) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurface,
            )
            if (searching || !mirrored && state.stage in listOf(Stage.CONNECTING, Stage.NEGOTIATING, Stage.RETRY)) {
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (!mirrored && !searching) {
                state.transport?.let { Text(it.label) }
                state.protocol?.let { Text("Protocolo $it") }
                state.detail?.let { Text(it) }
                state.retryAtMs?.let { deadline ->
                    val now = rememberElapsedMillis()
                    Text("Nova tentativa em ${((deadline - now).coerceAtLeast(0) + 999) / 1_000} s")
                }
                if (state.stage == Stage.RETRY || state.stage == Stage.ERROR) {
                    Text("Confira se a ignição está ligada (painel aceso ou motor ligado) e se nenhum outro app está conectado ao scanner.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun rememberElapsedMillis(): Long {
    val lifecycle = LocalLifecycleOwner.current
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = SystemClock.elapsedRealtime()
                delay(1000)
            }
        }
    }
    return now
}

@Composable
private fun DashboardShell(modifier: Modifier, current: Destination, select: (Destination) -> Unit,
    content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(modifier) {
        val factor = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val rail = maxWidth > maxHeight && maxWidth.value >= 585 * factor
        val scroll = maxWidth.value < 332 * factor
        Row(Modifier.fillMaxSize()) {
            if (rail) Surface(color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.width(94.dp * factor).fillMaxHeight().verticalScroll(rememberScrollState())
                    .padding(horizontal = 5.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Destination.entries.forEach { item ->
                        NavButton(item, item == current, Modifier.fillMaxWidth().heightIn(min = 54.dp), select)
                    }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Column(Modifier.weight(1f).fillMaxWidth(), content = content)
                if (!rail) Surface(color = MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().then(if (scroll) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                        .padding(4.dp)) {
                        Destination.entries.forEach { item ->
                            NavButton(item, item == current,
                                (if (scroll) Modifier.width(78.dp * factor) else Modifier.weight(1f)).heightIn(min = 56.dp), select)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavButton(item: Destination, active: Boolean, modifier: Modifier, select: (Destination) -> Unit) {
    val tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val icon = remember(item) {
        PathParser().parsePathString(when (item) {
            Destination.DASHBOARD -> "M3 18 A10 10 0 1 1 21 18 L3 18 M12 14 L17 9 M5 12 L6 12 M12 5 L12 6"
            Destination.SCANNER -> "M4 8 V4 H8 M16 4 H20 V8 M4 16 V20 H8 M16 20 H20 V16 M3 12 H8 L10 8 L14 16 L16 12 H21"
            Destination.RADAR -> "M12 2 A10 10 0 1 0 22 12 M12 7 A5 5 0 1 0 17 12 M12 12 L20 4"
            Destination.TRIPS -> "M5 7 A2 2 0 1 0 5 3 A2 2 0 1 0 5 7 M7 5 H16 Q22 5 20 10 Q19 12 16 12 H8 Q2 12 4 17 Q5 19 8 19 H17 M19 21 A2 2 0 1 0 19 17 A2 2 0 1 0 19 21"
            Destination.DIAGNOSIS -> "M4 3 H15 L20 8 V21 H4 Z M14 3 V9 H20 M8 13 H16 M8 17 H13"
        }).toPath()
    }
    Column(modifier.clip(RoundedCornerShape(14.dp))
        .background(if (active) MaterialTheme.colorScheme.primaryContainer else ComposeColor.Transparent)
        .selectable(active, role = Role.Tab) { select(item) },
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        androidx.compose.foundation.Canvas(Modifier.size(22.dp)) {
            scale(size.width/24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
                drawPath(icon,tint,style = Stroke(1.85f,cap=StrokeCap.Round,join=StrokeJoin.Round))
            }
        }
        Text(if (item == Destination.DIAGNOSIS) "Análise" else item.label, color = tint,
            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold,
            maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}
