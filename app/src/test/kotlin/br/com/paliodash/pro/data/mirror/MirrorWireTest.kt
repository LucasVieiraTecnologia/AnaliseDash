package br.com.paliodash.pro.data.mirror

import br.com.paliodash.pro.data.ai.diagnosticJson
import br.com.paliodash.pro.domain.*
import java.net.InetAddress
import java.net.ServerSocket
import java.security.GeneralSecurityException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class MirrorWireTest {
    private val key = ByteArray(16) { it.toByte() }
    private fun exchange(data: String, clientKey: ByteArray = key): String {
        val host = InetAddress.getLoopbackAddress()
        return ServerSocket(0,1,host).use { server ->
            server.soTimeout = 2500
            val task = FutureTask<Unit> {
                server.accept().use { MirrorWire.reply(it,key) { data } }
            }
            Thread(task).start()
            try { MirrorWire.read(host,server.localPort,clientKey) }
            finally { task.get(3,TimeUnit.SECONDS) }
        }
    }

    @Test fun encryptedEcoRoundTrip() {
        val source = VehicleHealth(reason="Tensão e rotação",speed=HealthReading(78.0,1,"ECU"),
            eco=EcoSnapshot.from(TripSample(78.0,6.0),TripTotals(17.0,1.4,17.0,1.4),5.89))
            .forMirror(Stage.LIVE,120)
        val json = diagnosticJson.encodeToString(VehicleHealth.serializer(),source)
        assertEquals(source,diagnosticJson.decodeFromString(VehicleHealth.serializer(),exchange(json)))
    }
    @Test(expected=GeneralSecurityException::class)
    fun rejectsDifferentKey() { exchange("test",ByteArray(16)) }
    @Test fun olderFormat() {
        val old = exchange("""{"reason":"Galaxy","level":"LIMITED"}""")
        val result = diagnosticJson.decodeFromString(VehicleHealth.serializer(),old)
        assertNull(result.eco)
        assertEquals("Galaxy",result.reason)
    }
    @Test fun radarSameTransport() {
        val radar = RadarMirrorReading(true,44,"abc",150)
        val encoded = diagnosticJson.encodeToString(RadarMirrorReading.serializer(),radar)
        assertEquals(radar,diagnosticJson.decodeFromString(RadarMirrorReading.serializer(),exchange(encoded)))
    }
    @Test fun acceptsOnlyPrivateLocalIpv4() {
        assertEquals("192.168.43.1", parseLocalIpv4(" 192.168.43.1 ")?.hostAddress)
        assertEquals("10.0.0.5", parseLocalIpv4("10.0.0.5")?.hostAddress)
        assertEquals("172.16.0.2", parseLocalIpv4("172.16.0.2")?.hostAddress)
        assertNull(parseLocalIpv4("127.0.0.1"))
        assertNull(parseLocalIpv4("8.8.8.8"))
        assertNull(parseLocalIpv4("172.32.0.1"))
        assertNull(parseLocalIpv4("192.168.1.256"))
        assertNull(parseLocalIpv4("192.168.1"))
        assertNull(parseLocalIpv4("192.168.1.-1"))
        assertNull(parseLocalIpv4("localhost"))
    }

    @Test fun webCarServerEnforcesPinOnStateEndpoint() = kotlinx.coroutines.runBlocking {
        val host = InetAddress.getByName("127.0.0.1")
        val server = WebCarServer(
            bindAddress = host,
            pin = "7394",
            stateProvider = { WebCarState(speedKmh = 62, speedSource = "ECU", rpm = 2400, coolantC = 88, voltageV = 14.1) },
            port = 0,
        )
        server.start(this)
        try {
            val port = server.localPort
            fun open(path: String): java.net.HttpURLConnection =
                (java.net.URL("http://127.0.0.1:$port$path").openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 2_000
                    readTimeout = 2_000
                    useCaches = false
                }

            val okConn = open("/api/state?pin=7394")
            try {
                assertEquals(200, okConn.responseCode)
                val body = okConn.inputStream.bufferedReader().use { it.readText() }
                assertTrue(body.contains("\"speedKmh\":62"))
                assertTrue(body.contains("\"coolantC\":88"))
            } finally {
                okConn.disconnect()
            }

            val badConn = open("/api/state?pin=0000")
            try {
                assertEquals(401, badConn.responseCode)
                badConn.errorStream?.close()
            } finally {
                badConn.disconnect()
            }

            val missingConn = open("/api/state")
            try {
                assertEquals(401, missingConn.responseCode)
                missingConn.errorStream?.close()
            } finally {
                missingConn.disconnect()
            }

            val htmlConn = open("/?pin=7394")
            try {
                assertEquals(200, htmlConn.responseCode)
                val html = htmlConn.inputStream.bufferedReader().use { it.readText() }
                assertTrue(html.contains("Dado Inteligente Dash"))
            } finally {
                htmlConn.disconnect()
            }
        } finally {
            server.close()
        }
    }
}
