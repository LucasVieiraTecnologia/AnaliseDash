package br.com.paliodash.pro.data.obd

import br.com.paliodash.pro.domain.AdapterTarget
import br.com.paliodash.pro.domain.BluetoothKind
import br.com.paliodash.pro.domain.Signal
import br.com.paliodash.pro.domain.VehicleIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveObdTest {
    @Test fun firstEcuReadingStartsTelemetryAndUnsupportedVinIsNotRequested() = runBlocking {
        val events = mutableListOf<String>()
        val link = ScriptedLink(events, mapOf("0900" to "490010000000", "0904" to "49040143414C31"))
        val identities = mutableListOf<VehicleIdentity>()
        val stopped = runScanner(events, listOf(link)) {
            identities += it
            throw TestFinished()
        }

        assertTrue(stopped is TestFinished)
        assertEquals(listOf("stage:CONNECTING", "stage:NEGOTIATING", "stage:LIVE"), events.filter { it.startsWith("stage:") })
        assertTrue("send:ATSW00" !in events)
        assertTrue(events.indexOf("read:0105") < events.indexOf("stage:LIVE"))
        assertTrue(events.indexOf("temperature:85.0") < events.indexOf("send:0900"))
        assertTrue("send:0902" !in events)
        assertTrue(events.subList(events.indexOf("send:0900") + 1, events.indexOf("send:0904")).any { it.startsWith("read:01") })
        assertEquals(listOf(VehicleIdentity(null, listOf("CAL1"), "A5")), identities)
        assertTrue(link.closed)
    }

    @Test fun fallsBackToExplicitKwpWhenAutoNegotiatesBitmapButDeliversNoLivePids() = runBlocking {
        val events = mutableListOf<String>()
        val first = ScriptedLink(
            events,
            mapOf("0105" to "NO DATA", "010C" to "NO DATA", "ATRV" to "12.4V"),
        )
        val second = ScriptedLink(events, mapOf("0900" to "NO DATA", "0902" to "NO DATA", "0904" to "NO DATA"))
        val identities = mutableListOf<VehicleIdentity>()
        val stopped = runScanner(events, listOf(first, second)) {
            identities += it
            throw TestFinished()
        }

        assertTrue(stopped is TestFinished)
        assertTrue("send:ATTP0" in events)
        assertTrue("send:ATTP5" in events)
        assertEquals(1, events.count { it == "stage:LIVE" })
        assertEquals(0, events.count { it == "stage:RETRY" })
        assertTrue(first.closed && second.closed)
    }

    @Test fun optionalVinTimeoutReopensTheLinkAndKeepsTelemetryWithManualIdentification() = runBlocking {
        val events = mutableListOf<String>()
        val first = ScriptedLink(events, mapOf("0900" to "490040000000", "0902" to null))
        val second = ScriptedLink(events, emptyMap())
        val identities = mutableListOf<VehicleIdentity>()
        val stopped = runScanner(events, listOf(first, second)) {
            identities += it
            throw TestFinished()
        }

        assertTrue(stopped is TestFinished)
        assertEquals(2, events.count { it == "stage:LIVE" })
        assertEquals(1, events.count { it == "stage:RETRY" })
        assertEquals(1, events.count { it == "send:0902" })
        assertEquals(1, events.count { it == "send:0900" })
        assertTrue(events.indexOf("close") < events.indexOf("stage:RETRY"))
        assertEquals(listOf(VehicleIdentity(null, emptyList(), "A5")), identities)
        assertTrue(first.closed && second.closed)
    }

    @Test fun fallsBackToAlternateTransportWhenReconnectFailsBeforeLive() = runBlocking {
        val events = mutableListOf<String>()
        val opened = mutableListOf<BluetoothKind>()
        var attempts = 0
        var time = 0L
        val connector = object : ElmConnector {
            override fun options(target: AdapterTarget) = listOf(BluetoothKind.BLE, BluetoothKind.SPP)
            override suspend fun open(target: AdapterTarget, kind: BluetoothKind): ElmLink {
                opened += kind
                attempts++
                return when (attempts) {
                    // Initial BLE session goes LIVE then drops on VIN read
                    1 -> ScriptedLink(events, mapOf("0900" to "490040000000", "0902" to null), kind)
                    // Reconnect on pinned BLE fails before LIVE; next retry fails BLE again and falls back to SPP
                    2, 3 -> throw java.io.IOException("BLE falhou")
                    else -> ScriptedLink(events, emptyMap(), kind)
                }
            }
        }
        val scanner = LiveObd(connector, nowMs = { time }, pause = { time += it })
        val stopped = runCatching {
            withTimeout(15_000) {
                scanner.run(
                    target = AdapterTarget("Vgate dual", bleAddress = "00:00:00:00:00:01", classicAddress = "00:00:00:00:00:02"),
                    state = { events += "stage:${it.stage.name}" },
                    telemetry = {},
                    codes = {},
                    requestedPid = { null },
                    diagnostics = {},
                    hooks = ProObdHooks(identity = { throw TestFinished() }),
                )
            }
        }.exceptionOrNull()

        assertTrue(stopped is TestFinished)
        assertEquals(listOf(BluetoothKind.BLE, BluetoothKind.BLE, BluetoothKind.BLE, BluetoothKind.SPP), opened)
    }

    @Test fun sendsAtat0OnLegacyBusAndKeepsTelemetryWhenMode09Fails() = runBlocking {
        val events = mutableListOf<String>()
        val link = ScriptedLink(
            events,
            mapOf("0900" to "UNABLE TO CONNECT", "0902" to "NO DATA", "0904" to "NO DATA"),
        )
        val identities = mutableListOf<VehicleIdentity>()
        val stopped = runScanner(events, listOf(link)) {
            identities += it
            throw TestFinished()
        }

        assertTrue(stopped is TestFinished)
        assertTrue("send:ATAT0" in events)
        assertTrue(events.indexOf("send:ATAT0") < events.indexOf("send:0105"))
        assertEquals(1, events.count { it == "stage:LIVE" })
        assertEquals(0, events.count { it == "stage:RETRY" })
        assertTrue(link.closed)
    }

    @Test fun staysLiveBeyond60SecondsOnPalioObdBr1WithOnlyMilAndAdapterVoltage() = runBlocking {
        val events = mutableListOf<String>()
        val link = ScriptedLink(
            events,
            mapOf(
                "0100" to "410080000000",
                "ATDPN" to "5",
                "010C" to "NO DATA",
                "0105" to "NO DATA",
                "010D" to "NO DATA",
                "0101" to "410100076100",
                "ATRV" to "14.0V",
                "0900" to "NO DATA",
                "0902" to "NO DATA",
                "0904" to "NO DATA",
                "03" to "4300",
                "07" to "4700",
            ),
        )
        var time = 0L
        var lastReadiness: String? = null
        var lastPending: Set<String>? = null
        var lastConfirmed: Set<String>? = null
        var lastVoltage: Double? = null
        val connector = object : ElmConnector {
            override fun options(target: AdapterTarget) = listOf(BluetoothKind.BLE)
            override suspend fun open(target: AdapterTarget, kind: BluetoothKind): ElmLink = link
        }
        val scanner = LiveObd(connector, nowMs = { time }, pause = { time += it })
        val stopped = runCatching {
            withTimeout(35_000) {
                scanner.run(
                    target = AdapterTarget("IOS-Vlink", bleAddress = "00:00:00:00:00:01"),
                    state = { events += "stage:${it.stage.name}" },
                    telemetry = {
                        lastVoltage = it.readings[Signal.ADAPTER_VOLTAGE]?.value
                        if (time >= 65_000L) throw TestFinished()
                    },
                    codes = { lastConfirmed = it },
                    requestedPid = { null },
                    diagnostics = {},
                    hooks = ProObdHooks(
                        identity = {},
                        evidence = { ev ->
                            if (ev.readiness != null) lastReadiness = ev.readiness
                            if (ev.pending != null) lastPending = ev.pending
                        },
                    ),
                    preferLegacyFirst = { true },
                )
            }
        }.exceptionOrNull()

        assertTrue("Expected TestFinished but got $stopped", stopped is TestFinished)
        assertEquals(1, events.count { it == "stage:LIVE" })
        assertEquals(0, events.count { it == "stage:RETRY" })
        assertTrue("send:ATTP4" !in events)
        assertTrue("send:ATTP6" !in events)
        assertTrue(events.indexOf("send:0101") in 0 until events.indexOf("send:ATRV"))
        assertTrue(events.count { it == "send:0101" } >= 10)
        assertEquals(emptySet<String>(), lastConfirmed)
        assertEquals(emptySet<String>(), lastPending)
        assertEquals("6 de 6 concluídos", lastReadiness)
        assertEquals(14.0, lastVoltage ?: Double.NaN, 0.001)
        assertTrue(link.closed)
    }

    private suspend fun runScanner(
        events: MutableList<String>,
        links: List<ScriptedLink>,
        identified: suspend (VehicleIdentity) -> Unit,
    ): Throwable? {
        val remaining = ArrayDeque(links)
        var time = 0L
        val connector = object : ElmConnector {
            override fun options(target: AdapterTarget) = listOf(BluetoothKind.BLE)
            override suspend fun open(target: AdapterTarget, kind: BluetoothKind): ElmLink = remaining.removeFirst()
        }
        val scanner = LiveObd(connector, nowMs = { time }, pause = { time += it })
        return runCatching {
            withTimeout(25_000) {
                scanner.run(
                    target = AdapterTarget("Vgate simulado", bleAddress = "00:00:00:00:00:01"),
                    state = { events += "stage:${it.stage.name}" },
                    telemetry = { events += "temperature:${it.readings[Signal.ECT]?.value}" },
                    codes = {},
                    requestedPid = { null },
                    diagnostics = {},
                    hooks = ProObdHooks(identity = identified),
                )
            }
        }.exceptionOrNull()
    }

    private class ScriptedLink(
        private val events: MutableList<String>,
        private val overrides: Map<String, String?>,
        override val kind: BluetoothKind = BluetoothKind.BLE,
    ) : ElmLink {
        private lateinit var command: String
        var closed = false
            private set

        override suspend fun write(bytes: ByteArray) {
            command = bytes.decodeToString().removeSuffix("\r")
            events += "send:$command"
        }

        override suspend fun read(): ByteArray {
            val reply = if (command in overrides) overrides[command] ?: awaitCancellation()
            else when (command) {
                "ATZ" -> "ELM327 v1.5"
                "ATE0", "ATL0", "ATS0", "ATH0", "ATM0", "ATAT0", "ATAT1",
                "ATTP0", "ATTP3", "ATTP4", "ATTP5", "ATPC",
                -> "OK"
                "ATDPN" -> "A5"
                "0100" -> "410008100000"
                "0105" -> "41057D"
                "010C" -> "410C0C80"
                "ATRV" -> "14.1V"
                else -> error("Consulta inesperada: $command")
            }
            events += "read:$command"
            return "$reply>".encodeToByteArray()
        }

        override fun close() {
            closed = true
            events += "close"
        }
    }

    private class TestFinished : CancellationException()
}
