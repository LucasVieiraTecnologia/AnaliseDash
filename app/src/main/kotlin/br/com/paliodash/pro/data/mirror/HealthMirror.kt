package br.com.paliodash.pro.data.mirror

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import br.com.paliodash.pro.data.ai.diagnosticJson
import br.com.paliodash.pro.domain.LinkStep
import br.com.paliodash.pro.domain.VehicleHealth
import br.com.paliodash.pro.domain.mirrorKeyFromCode
import br.com.paliodash.pro.domain.mirrorStep
import br.com.paliodash.pro.domain.normalizedPin
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal data class MirrorShare(
    val address: String,
    val pin: String,
    val key: String,
    val webUrl: String,
)

internal class HealthMirror(
    context: Context,
    private val scope: CoroutineScope,
    private val radar: (() -> RadarMirrorReading)? = null,
    private val webState: (() -> WebCarState)? = null,
    private val health: () -> VehicleHealth = { VehicleHealth() },
) {
    private val port = if (radar == null) 45873 else 45874
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val prefs = context.getSharedPreferences("mirror_prefs", Context.MODE_PRIVATE)
    private val random = SecureRandom()
    private val mutableShare = MutableStateFlow<MirrorShare?>(null)
    val share = mutableShare.asStateFlow()
    private val mutableRemote = MutableStateFlow<VehicleHealth?>(null)
    val remote = mutableRemote.asStateFlow()
    private val mutableMessage = MutableStateFlow<String?>(null)
    val message = mutableMessage.asStateFlow()
    private val mutableRadar = MutableStateFlow<RadarMirrorReading?>(null)
    val remoteRadar = mutableRadar.asStateFlow()
    private val mutableReceiving = MutableStateFlow(false)
    val receiving = mutableReceiving.asStateFlow()
    private val mutableLink = MutableStateFlow<LinkStep?>(null)
    val link = mutableLink.asStateFlow()
    private var server: Job? = null
    private var receiver: Job? = null
    @Volatile private var activeListener: ServerSocket? = null
    @Volatile private var activeDiscovery: DatagramSocket? = null
    @Volatile private var activeWebServer: WebCarServer? = null

    fun lastIp(): String = prefs.getString("last_ip", "").orEmpty()
    fun lastPin(): String = prefs.getString("last_pin", "").orEmpty()

    fun savedPin(): String {
        prefs.getString("share_pin", null)?.let(::normalizedPin)?.let { return it }
        return generateAndStorePin(exclude = null)
    }

    fun regeneratePin(): String {
        val current = prefs.getString("share_pin", null)?.let(::normalizedPin)
        val next = generateAndStorePin(exclude = current)
        val previous = server
        if (previous?.isActive == true) {
            scope.launch {
                stop()
                previous.cancelAndJoin()
                startSharing()
            }
        }
        return next
    }

    private fun generateAndStorePin(exclude: String?): String {
        var candidate: String
        do {
            candidate = String.format(Locale.ROOT, "%04d", random.nextInt(10_000))
        } while (candidate == exclude)
        prefs.edit().putString("share_pin", candidate).apply()
        return candidate
    }

    fun startSharing() {
        if (server?.isActive == true || receiver?.isActive == true) return
        mutableMessage.value = null
        val pin = savedPin()
        val key = mirrorKeyFromCode(pin) ?: return
        val keyHex = key.joinToString("") { "%02x".format(Locale.ROOT, it) }
        server = scope.launch(Dispatchers.IO) {
            var discoveryJob: Job? = null
            var webServer: WebCarServer? = null
            try {
                val initialAddress = wifiAddress() ?: throw IOException("Conecte o Galaxy a uma rede Wi-Fi, roteador (Hotspot) ou cabo USB.")
                val hostIp = initialAddress.hostAddress.orEmpty()
                val wildcard = InetAddress.getByName("0.0.0.0")
                val webUrl = "http://$hostIp:${WebCarServer.DEFAULT_PORT}/?pin=$pin"
                ServerSocket().use { listener ->
                    activeListener = listener
                    listener.reuseAddress = true
                    listener.bind(InetSocketAddress(wildcard, port))
                    listener.soTimeout = 800
                    if (radar == null) {
                        discoveryJob = launchDiscoveryResponder(hostIp)
                        webServer = runCatching {
                            WebCarServer(wildcard, pin, stateProvider = { webState?.invoke() ?: fallbackWebState() }).also {
                                activeWebServer = it
                                it.start(this)
                            }
                        }.getOrNull()
                    }
                    mutableShare.value = MirrorShare(hostIp, pin, keyHex, webUrl)
                    var lastNetCheck = android.os.SystemClock.elapsedRealtime()
                    while (currentCoroutineContext().isActive) {
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - lastNetCheck >= 2_500L) {
                            lastNetCheck = now
                            val latestIp = wifiAddress()?.hostAddress
                            if (latestIp != null && latestIp != mutableShare.value?.address) {
                                val updatedUrl = "http://$latestIp:${WebCarServer.DEFAULT_PORT}/?pin=$pin"
                                mutableShare.value = MirrorShare(latestIp, pin, keyHex, updatedUrl)
                            }
                        }
                        try {
                            listener.accept().use { peer ->
                                if (peer.inetAddress.isSiteLocalAddress || peer.inetAddress.isLoopbackAddress) {
                                    runCatching { reply(peer, key) }
                                }
                            }
                        } catch (_: SocketTimeoutException) {
                            // Check cancellation and network changes between connections.
                        }
                    }
                }
            } catch (_: SecurityException) {
                if (currentCoroutineContext().isActive) mutableMessage.value = "O Android bloqueou o acesso à rede local."
            } catch (failure: IOException) {
                if (currentCoroutineContext().isActive) mutableMessage.value = failure.message ?: "Falha ao compartilhar pela rede local."
            } finally {
                discoveryJob?.cancel()
                runCatching { activeDiscovery?.close() }
                activeDiscovery = null
                runCatching { webServer?.close() }
                activeWebServer = null
                activeListener = null
                key.fill(0)
                mutableShare.value = null
            }
        }
    }

    private fun fallbackWebState(): WebCarState {
        val current = health()
        return WebCarState(
            speedKmh = current.speed?.value?.toInt(),
            speedSource = current.speed?.source ?: "ECU",
            rpm = current.rpm?.value?.toInt(),
            coolantC = current.temperature?.value?.toInt(),
            voltageV = current.voltage?.value,
            instantKmL = current.eco?.instant,
            hourlyLh = current.eco?.hourly,
            averageKmL = current.eco?.average,
            tripKm = current.eco?.km,
            level = current.level.name,
            levelLabel = current.level.label,
            reason = current.reason,
            simulation = current.simulation,
        )
    }

    private fun launchDiscoveryResponder(defaultHostIp: String): Job = scope.launch(Dispatchers.IO) {
        runCatching {
            DatagramSocket(null).use { socket ->
                activeDiscovery = socket
                socket.reuseAddress = true
                socket.broadcast = true
                socket.soTimeout = 800
                socket.bind(InetSocketAddress("0.0.0.0", DISCOVERY_PORT))
                val buffer = ByteArray(128)
                while (currentCoroutineContext().isActive) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        socket.receive(packet)
                        val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8).trim()
                        if (text == DISCOVERY_QUERY && packet.address.isSiteLocalAddress) {
                            val replyIp = matchingLocalIp(packet.address) ?: wifiAddress()?.hostAddress ?: defaultHostIp
                            val responseBytes = "$DISCOVERY_REPLY_PREFIX$replyIp".toByteArray(Charsets.UTF_8)
                            val replyPacket = DatagramPacket(
                                responseBytes,
                                responseBytes.size,
                                packet.address,
                                packet.port,
                            )
                            runCatching { socket.send(replyPacket) }
                        }
                    } catch (_: SocketTimeoutException) {
                        // Poll cancellation.
                    }
                }
            }
        }
    }

    private fun matchingLocalIp(peer: InetAddress): String? = runCatching {
        val peerBytes = (peer as? Inet4Address)?.address ?: return null
        val peerInt = peerBytes.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
        NetworkInterface.getNetworkInterfaces()?.toList()?.firstNotNullOfOrNull { iface ->
            if (!iface.isUp || iface.isLoopback) return@firstNotNullOfOrNull null
            iface.interfaceAddresses.firstNotNullOfOrNull { ia ->
                val addr = ia.address as? Inet4Address ?: return@firstNotNullOfOrNull null
                if (!addr.isSiteLocalAddress) return@firstNotNullOfOrNull null
                val prefix = ia.networkPrefixLength.toInt()
                if (prefix !in 1..32) return@firstNotNullOfOrNull null
                val mask = if (prefix == 32) -1 else (-1 shl (32 - prefix))
                val localInt = addr.address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
                if ((localInt and mask) == (peerInt and mask)) addr.hostAddress else null
            }
        }
    }.getOrNull()

    fun startReceiving(ip: String, code: String): Boolean {
        if (server?.isActive == true || receiver?.isActive == true) return false
        val trimmedIp = ip.trim()
        val address = parseLocalIpv4(trimmedIp)
        val key = mirrorKeyFromCode(code)
        if (address == null || key == null) {
            mutableMessage.value = "Informe o IPv4 local e o PIN de 4 dígitos (ou a chave de 32 caracteres) exibidos no Galaxy."
            return false
        }
        prefs.edit().putString("last_ip", trimmedIp).apply()
        normalizedPin(code)?.let { prefs.edit().putString("last_pin", it).apply() }
        launchReceiver(address, key)
        return true
    }

    fun connectAutomatically(code: String): Boolean {
        if (server?.isActive == true || receiver?.isActive == true) return false
        val key = mirrorKeyFromCode(code)
        if (key == null) {
            mutableMessage.value = "Digite o PIN de 4 dígitos exibido no celular."
            return false
        }
        normalizedPin(code)?.let { prefs.edit().putString("last_pin", it).apply() }
        mutableMessage.value = "Procurando o Galaxy na rede Wi-Fi…"
        if (radar == null) {
            mutableLink.value = LinkStep.WAIT
            mutableRemote.value = VehicleHealth(reason = "Procurando o Galaxy na rede Wi-Fi…")
        }
        mutableReceiving.value = true
        receiver = scope.launch(Dispatchers.IO) {
            var found: InetAddress? = null
            var wrongKey = false
            try {
                val candidates = discoveryCandidates()
                for (candidate in candidates) {
                    currentCoroutineContext().ensureActive()
                    try {
                        val text = MirrorWire.read(candidate, port, key)
                        if (radar == null) {
                            val frame = diagnosticJson.decodeFromString(VehicleHealth.serializer(), text)
                            require(frame.eco?.valid() != false)
                            mutableLink.value = frame.mirrorStep()
                            mutableRemote.value = frame
                        } else {
                            mutableRadar.value = diagnosticJson.decodeFromString(RadarMirrorReading.serializer(), text)
                                .takeIf(RadarMirrorReading::isValid) ?: throw IllegalArgumentException()
                        }
                        found = candidate
                        break
                    } catch (_: GeneralSecurityException) {
                        wrongKey = true
                        break
                    } catch (_: IOException) {
                        // Try next candidate.
                    } catch (_: SecurityException) {
                        // Try next candidate.
                    } catch (_: IllegalArgumentException) {
                        found = candidate
                        break
                    }
                }
                currentCoroutineContext().ensureActive()
                if (wrongKey) {
                    key.fill(0)
                    mutableMessage.value = LinkStep.KEY.help
                    if (radar == null) {
                        mutableLink.value = LinkStep.KEY
                        mutableRemote.value = VehicleHealth(reason = LinkStep.KEY.help)
                    }
                    mutableReceiving.value = false
                    return@launch
                }
                val target = found
                if (target == null) {
                    key.fill(0)
                    val tip = "Galaxy não encontrado. Confira se a central está no Wi-Fi/hotspot do Galaxy e se \"Transmitir painel\" está ativo."
                    mutableMessage.value = tip
                    if (radar == null) {
                        mutableLink.value = LinkStep.NETWORK
                        mutableRemote.value = null
                    }
                    mutableReceiving.value = false
                    return@launch
                }
                target.hostAddress?.let { prefs.edit().putString("last_ip", it).apply() }
                mutableMessage.value = null
                pollLoop(target, key)
            } finally {
                key.fill(0)
                if (found == null) {
                    mutableRadar.value = null
                    if (wrongKey) {
                        // Keep KEY message visible until user retries or stops.
                    } else if (radar == null && mutableLink.value == LinkStep.WAIT) {
                        mutableLink.value = null
                        mutableRemote.value = null
                    }
                    mutableReceiving.value = false
                }
            }
        }
        return true
    }

    private fun launchReceiver(address: InetAddress, key: ByteArray) {
        mutableMessage.value = null
        if (radar == null) {
            mutableLink.value = LinkStep.WAIT
            mutableRemote.value = VehicleHealth(reason = "Conectando ao Galaxy")
        }
        mutableReceiving.value = true
        receiver = scope.launch(Dispatchers.IO) {
            pollLoop(address, key)
        }
    }

    private suspend fun pollLoop(address: InetAddress, key: ByteArray) {
        try {
            while (currentCoroutineContext().isActive) {
                val failure = try {
                    val begin = android.os.SystemClock.elapsedRealtime()
                    val text = MirrorWire.read(address, port, key)
                    currentCoroutineContext().ensureActive()
                    if (android.os.SystemClock.elapsedRealtime() - begin > 1800) throw IOException()
                    if (radar == null) {
                        val frame = diagnosticJson.decodeFromString(VehicleHealth.serializer(), text)
                        require(frame.eco?.valid() != false)
                        mutableLink.value = frame.mirrorStep()
                        mutableRemote.value = frame
                    } else {
                        mutableRadar.value = diagnosticJson.decodeFromString(RadarMirrorReading.serializer(), text)
                            .takeIf(RadarMirrorReading::isValid) ?: throw IllegalArgumentException()
                    }
                    null
                } catch (_: IOException) {
                    LinkStep.NETWORK
                } catch (_: SecurityException) {
                    LinkStep.NETWORK
                } catch (_: GeneralSecurityException) {
                    LinkStep.KEY
                } catch (_: IllegalArgumentException) {
                    LinkStep.VERSION
                }
                currentCoroutineContext().ensureActive()
                mutableMessage.value = failure?.help
                if (failure != null) {
                    mutableRadar.value = null
                    if (radar == null) {
                        mutableLink.value = failure
                        mutableRemote.value = VehicleHealth(reason = failure.help)
                    }
                }
                delay(1_000)
            }
        } finally {
            key.fill(0)
            mutableRadar.value = null
            mutableLink.value = null
            mutableRemote.value = null
            mutableReceiving.value = false
        }
    }

    private fun discoveryCandidates(): List<InetAddress> {
        val seen = LinkedHashMap<String, InetAddress>()
        fun add(addr: InetAddress?) {
            val ip = addr?.hostAddress ?: return
            if (addr is Inet4Address && addr.isSiteLocalAddress) {
                seen.putIfAbsent(ip, addr)
            }
        }
        discoverViaUdp().forEach(::add)
        add(wifiGatewayAddress())
        parseLocalIpv4(lastIp())?.let(::add)
        for (hotspotIp in KNOWN_HOTSPOT_IPS) {
            parseLocalIpv4(hotspotIp)?.let(::add)
        }
        return seen.values.toList()
    }

    private fun discoverViaUdp(): List<InetAddress> = runCatching {
        val found = mutableListOf<InetAddress>()
        val targets = mutableSetOf<InetAddress>()
        targets += InetAddress.getByName("255.255.255.255")
        runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList()?.forEach { iface ->
                if (!iface.isUp || iface.isLoopback) return@forEach
                iface.interfaceAddresses.forEach { ia ->
                    ia.broadcast?.takeIf { it is Inet4Address }?.let(targets::add)
                }
            }
        }
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = 600
            val payload = DISCOVERY_QUERY.toByteArray(Charsets.UTF_8)
            for (target in targets) {
                runCatching {
                    socket.send(DatagramPacket(payload, payload.size, target, DISCOVERY_PORT))
                }
            }
            val deadline = android.os.SystemClock.elapsedRealtime() + 650L
            val buffer = ByteArray(128)
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                try {
                    val reply = DatagramPacket(buffer, buffer.size)
                    socket.receive(reply)
                    val text = String(reply.data, reply.offset, reply.length, Charsets.UTF_8).trim()
                    if (text.startsWith(DISCOVERY_REPLY_PREFIX)) {
                        val ip = text.removePrefix(DISCOVERY_REPLY_PREFIX).trim()
                        parseLocalIpv4(ip)?.let(found::add)
                    }
                } catch (_: SocketTimeoutException) {
                    break
                }
            }
        }
        found
    }.getOrDefault(emptyList())

    private fun wifiGatewayAddress(): Inet4Address? {
        val manager = connectivity ?: return null
        @Suppress("DEPRECATION")
        return manager.allNetworks.firstNotNullOfOrNull { network ->
            val capabilities = manager.getNetworkCapabilities(network)
            if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) null
            else manager.getLinkProperties(network)?.routes
                ?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
                ?.gateway as? Inet4Address
        }
    }

    fun stop() {
        server?.cancel()
        runCatching { activeWebServer?.close() }
        activeWebServer = null
        runCatching { activeDiscovery?.close() }
        activeDiscovery = null
        runCatching { activeListener?.close() }
        activeListener = null
        receiver?.cancel()
        mutableShare.value = null
        mutableReceiving.value = false
        mutableRadar.value = null
        mutableLink.value = null
        mutableRemote.value = null
        mutableMessage.value = null
    }

    private fun wifiAddress(): Inet4Address? {
        hotspotAddress(explicitAp = true)?.let { return it }
        return wifiClientAddress() ?: hotspotAddress(explicitAp = false)
    }

    private fun wifiClientAddress(): Inet4Address? {
        val manager = connectivity ?: return null
        @Suppress("DEPRECATION")
        return manager.allNetworks.firstNotNullOfOrNull { network ->
            val capabilities = manager.getNetworkCapabilities(network)
            if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) null
            else manager.getLinkProperties(network)?.linkAddresses?.map { it.address }
                ?.filterIsInstance<Inet4Address>()?.firstOrNull { it.isSiteLocalAddress }
        }
    }

    private fun hotspotAddress(explicitAp: Boolean): Inet4Address? = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList()?.filter {
            val ap = it.name.startsWith("ap") || it.name.startsWith("softap") || it.name.startsWith("swlan") ||
                it.name == "wlan1" || it.name == "wlan2" || it.name.startsWith("rndis") ||
                it.name.startsWith("ncm") || it.name.startsWith("usb")
            it.isUp && (ap || (!explicitAp && it.name.startsWith("wlan")))
        }?.firstNotNullOfOrNull { network ->
            network.inetAddresses.toList().filterIsInstance<Inet4Address>().firstOrNull { it.isSiteLocalAddress }
        }
    }.getOrNull()

    private fun reply(socket: Socket, key: ByteArray) = MirrorWire.reply(socket, key) {
        (radar?.let { diagnosticJson.encodeToString(RadarMirrorReading.serializer(), it()) }
            ?: diagnosticJson.encodeToString(VehicleHealth.serializer(), health()))
    }

    companion object {
        const val DISCOVERY_PORT = 45875
        private const val DISCOVERY_QUERY = "PALIODASH_FIND_V1"
        private const val DISCOVERY_REPLY_PREFIX = "PALIODASH_HERE_V1:"
        private val KNOWN_HOTSPOT_IPS = listOf("192.168.43.1", "192.168.187.1", "192.168.137.1", "192.168.42.129", "192.168.49.1")
    }
}

internal fun parseLocalIpv4(ip: String): InetAddress? {
    val parts = ip.trim().split('.')
    if (parts.size != 4 || parts.any { it.length !in 1..3 || it.any { char -> char !in '0'..'9' } }) return null
    val octets = parts.map { it.toInt() }
    if (octets.any { it !in 0..255 }) return null
    return InetAddress.getByAddress(octets.map { it.toByte() }.toByteArray()).takeIf { it.isSiteLocalAddress }
}
