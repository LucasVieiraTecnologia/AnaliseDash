package br.com.paliodash.pro.data.mirror

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import br.com.paliodash.pro.data.ai.diagnosticJson
import br.com.paliodash.pro.domain.VehicleHealth
import br.com.paliodash.pro.domain.LinkStep
import br.com.paliodash.pro.domain.mirrorStep
import br.com.paliodash.pro.domain.normalizedKey
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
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

internal data class MirrorShare(val address: String, val key: String)

internal class HealthMirror(
    context: Context,
    private val scope: CoroutineScope,
    private val radar: (() -> RadarMirrorReading)? = null,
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

    fun lastIp(): String = prefs.getString("last_ip", "").orEmpty()

    fun startSharing() {
        if (server?.isCompleted == false || receiver?.isCompleted == false) return
        mutableMessage.value = null
        server = scope.launch(Dispatchers.IO) {
            val key = ByteArray(16).also(random::nextBytes)
            try {
                val address = wifiAddress() ?: throw IOException("Conecte o Galaxy a uma rede Wi-Fi local.")
                ServerSocket().use { listener ->
                    activeListener = listener
                    listener.reuseAddress = true
                    listener.bind(InetSocketAddress(address, port))
                    listener.soTimeout = 800
                    mutableShare.value = MirrorShare(address.hostAddress.orEmpty(), key.joinToString("") { "%02x".format(Locale.ROOT, it) })
                    var lastNetCheck = android.os.SystemClock.elapsedRealtime()
                    while (currentCoroutineContext().isActive) {
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - lastNetCheck >= 2_500L) {
                            lastNetCheck = now
                            if (wifiAddress() != address) throw IOException("A rede Wi-Fi mudou. Gere uma nova chave.")
                        }
                        try {
                            listener.accept().use { peer -> runCatching { reply(peer, key) } }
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
                activeListener = null
                key.fill(0)
                mutableShare.value = null
            }
        }
    }

    fun startReceiving(ip: String, code: String): Boolean {
        if (server?.isCompleted == false || receiver?.isCompleted == false) return false
        val trimmedIp = ip.trim()
        val address = parseLocalIpv4(trimmedIp)
        val sanitized = normalizedKey(code)
        if (address == null || sanitized == null) {
            mutableMessage.value = "Informe o IPv4 local e a chave de 32 caracteres exibidos no Galaxy."
            return false
        }
        prefs.edit().putString("last_ip", trimmedIp).apply()
        mutableMessage.value = null
        val key = sanitized.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        if (radar == null) {
            mutableLink.value = LinkStep.WAIT
            mutableRemote.value = VehicleHealth(reason = "Conectando ao Galaxy")
        }
        mutableReceiving.value = true
        receiver = scope.launch(Dispatchers.IO) {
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
        return true
    }

    fun stop() {
        server?.cancel()
        runCatching { activeListener?.close() }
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
            val ap = it.name.startsWith("ap") || it.name.startsWith("softap") || it.name.startsWith("swlan")
            it.isUp && (ap || (!explicitAp && it.name.startsWith("wlan")))
        }?.firstNotNullOfOrNull { network ->
            network.inetAddresses.toList().filterIsInstance<Inet4Address>().firstOrNull { it.isSiteLocalAddress }
        }
    }.getOrNull()

    private fun reply(socket: Socket, key: ByteArray) = MirrorWire.reply(socket, key) {
        (radar?.let { diagnosticJson.encodeToString(RadarMirrorReading.serializer(), it()) }
            ?: diagnosticJson.encodeToString(VehicleHealth.serializer(), health()))
    }
}

internal fun parseLocalIpv4(ip: String): InetAddress? {
    val parts = ip.trim().split('.')
    if (parts.size != 4 || parts.any { it.length !in 1..3 || it.any { char -> char !in '0'..'9' } }) return null
    val octets = parts.map { it.toInt() }
    if (octets.any { it !in 0..255 }) return null
    return InetAddress.getByAddress(octets.map { it.toByte() }.toByteArray()).takeIf { it.isSiteLocalAddress }
}
