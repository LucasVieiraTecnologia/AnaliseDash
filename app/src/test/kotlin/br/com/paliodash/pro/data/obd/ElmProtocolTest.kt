package br.com.paliodash.pro.data.obd

import br.com.paliodash.pro.domain.BluetoothKind
import br.com.paliodash.pro.domain.ELM_TRACE_LIMIT
import br.com.paliodash.pro.domain.MonitorState
import br.com.paliodash.pro.domain.ObdProtocolMode
import br.com.paliodash.pro.domain.Signal
import br.com.paliodash.pro.domain.Stage
import br.com.paliodash.pro.domain.Telemetry
import br.com.paliodash.pro.domain.TelemetryRepository
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ElmProtocolTest {
    @Test fun continuousZeroRpmStopsEvenWhenSpeedIsUnsupported() {
        val timer = EngineOffTimer(speedSupported = false)
        for (now in 0L until 120_000L step 2_000L) {
            assertFalse(timer.observe(now, rpm = 0.0, speed = null))
        }
        assertTrue(timer.observe(120_000L, rpm = 0.0, speed = null))
    }

    @Test fun continuousZeroRpmAndSpeedStopTheSession() {
        val timer = EngineOffTimer(speedSupported = true)
        for (now in 0L until 120_000L step 2_000L) {
            assertFalse(timer.observe(now, rpm = 0.0, speed = 0.0))
        }
        assertTrue(timer.observe(120_000L, rpm = 0.0, speed = 0.0))
    }

    @Test fun movementMissingReadingsAndEngineRestartInterruptTheIdleTimer() {
        val interruptions = listOf(0.0 to 30.0, 0.0 to null, null to 0.0, 850.0 to 0.0)
        for ((rpm, speed) in interruptions) {
            val timer = EngineOffTimer(speedSupported = true)
            for (now in 0L until 118_000L step 2_000L) {
                assertFalse(timer.observe(now, rpm = 0.0, speed = 0.0))
            }
            assertFalse(timer.observe(118_000, rpm = rpm, speed = speed))
            assertFalse(timer.observe(120_000, rpm = 0.0, speed = 0.0))
        }
    }

    @Test fun aGapInRpmRestartsTheIdleTimer() {
        val timer = EngineOffTimer(speedSupported = false)
        for (now in 0L until 118_000L step 2_000L) {
            assertFalse(timer.observe(now, rpm = 0.0, speed = null))
        }
        assertFalse(timer.observe(124_000, rpm = 0.0, speed = null))
    }

    @Test fun milAndReadinessUseTheSameValidObdReply() {
        val reply = ElmParser.parse("0101", "41 01 81 17 03 01")
        assertEquals(1.0, ElmParser.decode(Signal.MIL, reply))
        assertEquals("3 de 5 concluídos", ElmParser.readiness(reply))
        assertNull(ElmParser.readiness(ElmParser.parse("0101", "41 01 81")))
    }

    @Test
    fun decodesMode01AndVoltageWithoutConfusingTheSources() {
        fun check(signal: Signal, frame: String, expected: Double) {
            val reply = ElmParser.parse(signal.elmCommand(), frame)
            assertEquals(expected, ElmParser.decode(signal, reply) ?: Double.NaN, 0.0001)
        }
        check(Signal.ECT, "0105\rSEARCHING...\n41 05 7D\r", 85.0)
        check(Signal.RPM, "0: 41 0C 1A F8", 1_726.0)
        check(Signal.SPEED, "410D4B", 75.0)
        check(Signal.MAP, "410B26", 38.0)
        check(Signal.IAT, "410F3C", 20.0)
        check(Signal.LOAD, "4104FF", 100.0)
        check(Signal.TPS, "411180", 128 * 100.0 / 255)
        check(Signal.ADVANCE, "410E96", 11.0)
        check(Signal.STFT, "410680", 0.0)
        check(Signal.LTFT, "410740", -50.0)
        check(Signal.ECU_VOLTAGE, "414236B0", 14.0)
        check(Signal.ADAPTER_VOLTAGE, "ATRV\r13,82v", 13.82)
        assertNull(ElmParser.decode(Signal.ECT, ElmParser.parse("0105", "410C1212")))
        assertNull(ElmParser.decode(Signal.ECT, ElmParser.parse("0105", "4105")))
        assertNull(ElmParser.decode(Signal.ECU_VOLTAGE, ElmParser.parse("0142", "13.82V")))
    }

    @Test
    fun readsPidBitmapAndRecognizesAdapterErrors() {
        val encoded = ElmParser.parse("0100", "BUS INIT: OK\r410089100001")
        assertEquals(setOf(0x01, 0x05, 0x08, 0x0C, 0x20), ElmParser.supportedPids(encoded, 0))
        assertNull(ElmParser.supportedPids(ElmParser.parse("0100", "41 00 89"), 0))
        val faults = mapOf(
            "NO DATA" to ElmFault.NO_DATA,
            "STOPPED" to ElmFault.STOPPED,
            "UNABLE TO CONNECT" to ElmFault.UNABLE_TO_CONNECT,
            "BUS INIT: ...ERROR" to ElmFault.INIT_FAILED,
            "BUS ERROR" to ElmFault.BUS_ERROR,
            "BUFFER FULL" to ElmFault.BUFFER_FULL,
            "<DATA ERROR" to ElmFault.DATA_ERROR,
            "LV RESET" to ElmFault.LOW_VOLTAGE_RESET,
            "?" to ElmFault.UNKNOWN_COMMAND,
        )
        faults.forEach { (text, result) ->
            assertEquals(result, ElmParser.parse("0105", text).fault)
        }
    }

    @Test
    fun serializesCommandsAndReassemblesFragmentedPrompts() = runBlocking {
        val link = TestLink()
        val session = ElmSession(link, commandGapMs = 0)
        val first = async(start = CoroutineStart.UNDISPATCHED) { session.command("0105", 2_000) }
        assertEquals("0105\r", link.sent.receive())
        val second = async(start = CoroutineStart.UNDISPATCHED) { session.command("010C", 2_000) }
        assertNull(link.sent.tryReceive().getOrNull())
        link.reply("0105\r41", "05", "7D\r", ">\r")
        assertEquals(85.0, ElmParser.decode(Signal.ECT, first.await()) ?: Double.NaN, 0.001)
        assertEquals("010C\r", link.sent.receive())
        link.reply("410C1AF8>")
        assertEquals(1_726.0, ElmParser.decode(Signal.RPM, second.await()) ?: Double.NaN, 0.001)
    }

    @Test
    fun timeoutPoisonsTheStreamEvenIfThePromptArrivesLater() = runBlocking {
        val link = TestLink()
        val session = ElmSession(link)
        val failure = runCatching { session.command("0105", 35) }.exceptionOrNull()
        assertTrue(failure is ElmTimeout)
        assertEquals("0105\r", link.sent.receive())
        link.reply("41057D>")
        val retry = runCatching { session.command("010C", 200) }.exceptionOrNull()
        assertTrue(retry is IllegalStateException)
        assertNull(link.sent.tryReceive().getOrNull())
    }

    @Test
    fun blocksWritingAndInjectedCommandsBeforeTheyReachBluetooth() = runBlocking {
        val link = TestLink()
        val session = ElmSession(link, commandGapMs = 0)
        for (command in listOf("04", "0800", "1101", "3B", "ATSH7E0", "ATSP5", "", "0105\r04", "01050", "0105\n")) {
            val failure = runCatching { session.command(command, 250) }.exceptionOrNull()
            assertTrue(command, failure is IllegalArgumentException)
            assertNull(link.sent.tryReceive().getOrNull())
        }
        val read = async { session.command("0105", 2_000) }
        link.expectAndReply("0105", "41057D")
        assertEquals(85.0, ElmParser.decode(Signal.ECT, read.await()))
    }

    @Test
    fun waitsAfterPromptBeforeSendingTheNextCommand() = runBlocking {
        val link = TestLink()
        val session = ElmSession(link, commandGapMs = 250)
        val first = async { session.command("0105", 2_000) }
        link.expectAndReply("0105", "41057D")
        first.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { session.command("010C", 2_000) }
        assertNull(withTimeoutOrNull(50) { link.sent.receive() })
        link.expectAndReply("010C", "410C1AF8")
        second.await()
        Unit
    }

    @Test
    fun stopsTheSessionOnBusErrorLowVoltageOrBufferSaturation() = runBlocking {
        for (reply in listOf("BUS ERROR", "CAN ERROR", "LV RESET", "BUFFER FULL")) {
            val link = TestLink()
            val session = ElmSession(link, commandGapMs = 0)
            val read = async { runCatching { session.command("0105", 2_000) } }
            link.expectAndReply("0105", "$reply\r41057D")
            assertTrue(reply, read.await().exceptionOrNull() is ObdConnectionStopped)
            assertTrue(runCatching { session.command("010C", 200) }.exceptionOrNull() is IllegalStateException)
            assertNull(link.sent.tryReceive().getOrNull())
        }
    }

    @Test
    fun triesAutomaticThenKwpOnlyAfterACompleteEcuFailure() = runBlocking {
        val link = TestLink()
        val init = async { ElmInitialization.negotiate(ElmSession(link, commandGapMs = 0), forceKwp = false) }
        link.replyInitialization()
        link.expectAndReply("ATTP0", "OK")
        link.expectAndReply("0100", "UNABLE TO CONNECT")
        link.expectAndReply("ATPC", "OK")
        link.expectAndReply("ATTP5", "OK")
        link.expectAndReply("0100", "410008100000")
        link.expectAndReply("ATDPN", "5")
        val result = init.await()
        assertEquals(Protocol.KWP_FAST, result.protocol)
        assertTrue(result.isLegacyBus)
        assertTrue(result.support.accepts(Signal.ECT))
        assertTrue(result.support.accepts(Signal.RPM))
        assertFalse(result.support.accepts(Signal.ECU_VOLTAGE))
        assertNull(link.sent.tryReceive().getOrNull())
    }

    @Test
    fun fallsThroughKwpFastToKwp5BaudAndIso9141() = runBlocking {
        val link = TestLink()
        val init = async { ElmInitialization.negotiate(ElmSession(link, commandGapMs = 0), forceKwp = false) }
        link.replyInitialization()
        link.expectAndReply("ATTP0", "OK")
        link.expectAndReply("0100", "UNABLE TO CONNECT")
        link.expectAndReply("ATPC", "OK")
        link.expectAndReply("ATTP5", "OK")
        link.expectAndReply("0100", "BUS INIT: ...ERROR")
        link.expectAndReply("ATPC", "OK")
        link.expectAndReply("ATTP4", "OK")
        link.expectAndReply("0100", "UNABLE TO CONNECT")
        link.expectAndReply("ATPC", "OK")
        link.expectAndReply("ATTP3", "OK")
        link.expectAndReply("0100", "BUS INIT: ...OK410008100000")
        link.expectAndReply("ATDPN", "3")
        val result = init.await()
        assertEquals(Protocol.ISO_9141, result.protocol)
        assertTrue(result.isLegacyBus)
        assertTrue(result.support.accepts(Signal.ECT))
        assertTrue(result.support.accepts(Signal.RPM))
    }

    @Test
    fun parsesInlineBusInitOkAndMultiEcuNoDataWithoutDroppingFrames() {
        val inline = ElmParser.parse("0100", "BUS INIT: ...OK410089100001")
        assertNull(inline.fault)
        assertEquals(setOf(0x01, 0x05, 0x08, 0x0C, 0x20), ElmParser.supportedPids(inline, 0))

        val multiEcu = ElmParser.parse("0105", "41057D\rNO DATA")
        assertNull(multiEcu.fault)
        assertEquals(85.0, ElmParser.decode(Signal.ECT, multiEcu) ?: Double.NaN, 0.001)

        val longSearching = ElmParser.parse("0105", "BUS INIT: ...\rSEARCHING....41 05 7D")
        assertNull(longSearching.fault)
        assertEquals(85.0, ElmParser.decode(Signal.ECT, longSearching) ?: Double.NaN, 0.001)

        val rxError = ElmParser.parse("0105", "<RX ERROR")
        assertEquals(ElmFault.DATA_ERROR, rxError.fault)
    }

    @Test
    fun prefersLegacyKwpFirstForPalioWhileKeepingCanFallback() {
        val palioOrder = ElmInitialization.protocolOrder(br.com.paliodash.pro.domain.ObdProtocolMode.AUTO, preferLegacyFirst = true)
        assertEquals(Protocol.KWP_FAST, palioOrder.first())
        assertTrue(Protocol.CAN_11_500 in palioOrder)
        assertTrue(Protocol.AUTO in palioOrder)

        val defaultOrder = ElmInitialization.protocolOrder(br.com.paliodash.pro.domain.ObdProtocolMode.AUTO, preferLegacyFirst = false)
        assertEquals(Protocol.AUTO, defaultOrder.first())
    }

    @Test
    fun continuesProbingWhenExplicitProtocolReportsBusOrCanError() = runBlocking {
        val trace = mutableListOf<String>()
        val link = TestLink()
        val session = ElmSession(link, commandGapMs = 0, onTrace = { trace += it })
        val init = async {
            ElmInitialization.negotiate(
                elm = session,
                candidates = listOf(Protocol.KWP_FAST, Protocol.CAN_11_500, Protocol.AUTO, Protocol.KWP_5BAUD),
                settlePause = {},
            )
        }
        link.replyInitialization()
        link.expectAndReply("ATTP5", "OK")
        link.expectAndReply("0100", "BUS ERROR")
        link.expectAndReply("ATPC", "OK")
        link.expectAndReply("ATTP6", "OK")
        link.expectAndReply("0100", "CAN ERROR")
        link.expectAndReply("ATPC", "OK")
        link.expectAndReply("ATTP0", "OK")
        link.expectAndReply("0100", "CAN ERROR")
        link.expectAndReply("ATPC", "OK")
        link.expectAndReply("ATTP4", "OK")
        link.expectAndReply("0100", "410008100000")
        link.expectAndReply("ATDPN", "4")
        val result = init.await()
        assertEquals(Protocol.KWP_5BAUD, result.protocol)
        assertTrue(result.isLegacyBus)
        assertTrue(trace.any { it.startsWith("ATTP5 ->") })
        assertTrue(trace.any { it.contains("BUS ERROR") })
        assertTrue(trace.any { it.contains("CAN ERROR") })

        val vinReply = async { session.command("0902", 1_000) }
        link.expectAndReply("0902", "NO DATA")
        vinReply.await()
        assertTrue(trace.none { it.startsWith("0902") })
        assertEquals(ElmFault.INIT_FAILED, ElmParser.parse("0100", "BUS BUSY").fault)
        assertEquals(ElmFault.INIT_FAILED, ElmParser.parse("0100", "FB ERROR").fault)
    }

    @Test
    fun wrapsFallbackPidTimeoutInProbeTimedOut() = runBlocking {
        val link = TestLink()
        val init = async {
            runCatching { ElmInitialization.negotiate(ElmSession(link, commandGapMs = 0), listOf(Protocol.AUTO)) }
        }
        link.replyInitialization()
        link.expectAndReply("ATTP0", "OK")
        link.expectAndReply("0100", "NO DATA")
        link.expectAndReply("ATDPN", "A5")
        assertEquals("010C\r", link.sent.receive())
        // Do not reply to 010C so it hits ElmTimeout and wraps into ProbeTimedOut(Protocol.AUTO)
        val error = withTimeoutOrNull(7_000) { init.await().exceptionOrNull() }
        assertTrue(error is ProbeTimedOut)
        assertEquals(Protocol.AUTO, (error as ProbeTimedOut).failedProtocol)
    }

    @Test
    fun stopsNegotiationWhenAutoReportsAnActiveBusError() = runBlocking {
        val link = TestLink()
        val init = async { runCatching { ElmInitialization.negotiate(ElmSession(link, 0), forceKwp = false) } }
        link.replyInitialization()
        link.expectAndReply("ATTP0", "OK")
        link.expectAndReply("0100", "BUS ERROR")
        assertTrue(init.await().exceptionOrNull() is ObdConnectionStopped)
        assertNull(link.sent.tryReceive().getOrNull())
    }

    @Test
    fun monitorsOnlyProvenSignalsWhenTheEcuOmitsItsBitmap() = runBlocking {
        val link = TestLink()
        val init = async { ElmInitialization.negotiate(ElmSession(link, 0), forceKwp = false) }
        link.replyInitialization()
        link.expectAndReply("ATTP0", "OK")
        link.expectAndReply("0100", "NO DATA")
        link.expectAndReply("ATDPN", "A6")
        link.expectAndReply("010C", "410C1AF8")
        link.expectAndReply("010D", "NO DATA")
        link.expectAndReply("0105", "41057D")
        val support = init.await().support
        assertEquals(setOf(Signal.ECT, Signal.RPM, Signal.ADAPTER_VOLTAGE), Signal.entries.filter(support::accepts).toSet())
        assertTrue(support.advertised.isEmpty())
    }

    @Test
    fun distinguishesAnEmptyCodeListFromAnUnavailableResponse() {
        assertEquals(emptySet<String>(), storedCodes(ElmParser.parse("03", "43")))
        assertEquals(emptySet<String>(), storedCodes(ElmParser.parse("03", "43 00")))
        assertEquals(emptySet<String>(), storedCodes(ElmParser.parse("07", "47 00"), "47"))
        assertNull(storedCodes(ElmParser.parse("03", "NO DATA")))
    }

    @Test
    fun simulatorReachesBothHeatThresholdsAndHasNoKmPerLiterWhileStationary() {
        val simulator = Simulator(0)
        assertNull(simulator.sample(0, null).simulatedConsumption?.kilometersPerLiter)
        assertTrue((simulator.sample(16_000, null).simulatedConsumption?.kilometersPerLiter ?: 0.0) > 0)
        val attention = simulator.sample(2_000, 0).freshValue(Signal.ECT, 2_000) ?: 0.0
        val critical = simulator.sample(5_000, 0).freshValue(Signal.ECT, 5_000) ?: 0.0
        assertTrue(attention in 100.0..<105.0)
        assertTrue(critical >= 105.0)
    }

    @Test
    fun closingOldSessionDoesNotClearNewSimulation() {
        val state = TelemetryRepository()
        val live = state.begin(MonitorState(stage = Stage.LIVE))
        state.begin(MonitorState(stage = Stage.SIMULATION))
        state.publishTelemetry(live, Telemetry(readings = Simulator(0).sample(0, null).readings))
        state.end(live)
        assertEquals(Stage.SIMULATION, state.state.value.stage)
        assertTrue(state.state.value.telemetry.readings.isEmpty())
    }

    @Test
    fun legacyProbeUsesAtat0AndEmitsAttemptMarkersWithTimeout() = runBlocking {
        val trace = mutableListOf<String>()
        val link = TestLink()
        val session = ElmSession(link, commandGapMs = 0, onTrace = { trace += it })
        val init = async {
            ElmInitialization.negotiate(
                elm = session,
                candidates = listOf(Protocol.KWP_FAST, Protocol.KWP_5BAUD),
                settlePause = {},
                legacyProbe = true,
                timeoutOverrides = mapOf(Protocol.KWP_5BAUD to 20_000L),
            )
        }
        link.replyInitialization(timingCommand = "ATAT0")
        link.expectAndReply("ATTP5", "OK")
        link.expectAndReply("0100", "UNABLE TO CONNECT")
        link.expectAndReply("ATPC", "OK")
        link.expectAndReply("ATTP4", "OK")
        link.expectAndReply("0100", "410008100000")
        link.expectAndReply("ATDPN", "4")
        val result = init.await()
        assertEquals(Protocol.KWP_5BAUD, result.protocol)
        assertTrue(trace.any { it.startsWith("ATAT0 ->") })
        assertTrue(trace.any { it == "--- tentativa 1/2: ISO 14230-4 KWP rápido (ATTP5, timeout 8000ms) ---" })
        assertTrue(trace.any { it == "--- tentativa 2/2: ISO 14230-4 KWP 5-baud (ATTP4, timeout 20000ms) ---" })
    }

    @Test
    fun manualKLineModesTryOnlyLegacyProtocolsThenAutoWithExpectedRetries() {
        assertEquals(
            listOf(Protocol.KWP_FAST, Protocol.KWP_5BAUD, Protocol.ISO_9141, Protocol.AUTO),
            ElmInitialization.protocolOrder(ObdProtocolMode.KWP_FAST),
        )
        assertEquals(
            listOf(Protocol.KWP_5BAUD, Protocol.KWP_FAST, Protocol.ISO_9141, Protocol.AUTO),
            ElmInitialization.protocolOrder(ObdProtocolMode.KWP_5BAUD),
        )
        assertEquals(
            listOf(Protocol.ISO_9141, Protocol.KWP_5BAUD, Protocol.KWP_FAST, Protocol.AUTO),
            ElmInitialization.protocolOrder(ObdProtocolMode.ISO_9141),
        )
        assertEquals(12_000L, Protocol.KWP_FAST.retryTimeoutMs)
        assertEquals(20_000L, Protocol.KWP_5BAUD.retryTimeoutMs)
        assertEquals(20_000L, Protocol.ISO_9141.retryTimeoutMs)
        assertNull(Protocol.CAN_11_500.retryTimeoutMs)
        assertNull(Protocol.AUTO.retryTimeoutMs)
    }

    @Test
    fun elmTraceKeepsTheLast120Lines() {
        assertEquals(120, ELM_TRACE_LIMIT)
        val repo = TelemetryRepository()
        val session = repo.begin(MonitorState(stage = Stage.NEGOTIATING))
        for (i in 1..150) {
            repo.appendTrace(session, "linha-$i")
        }
        val lines = repo.elmTrace.value
        assertEquals(ELM_TRACE_LIMIT, lines.size)
        assertEquals("linha-31", lines.first())
        assertEquals("linha-150", lines.last())
    }

    @Test
    fun probesUnadvertisedCoreAndExtendedPidsWhenBitmapOnlyAdvertisesMil() = runBlocking {
        val link = TestLink()
        val init = async {
            ElmInitialization.negotiate(
                elm = ElmSession(link, commandGapMs = 0),
                candidates = listOf(Protocol.KWP_FAST),
                settlePause = {},
                legacyProbe = true,
            )
        }
        link.replyInitialization(timingCommand = "ATAT0")
        link.expectAndReply("ATTP5", "OK")
        link.expectAndReply("0100", "410080000000")
        link.expectAndReply("ATDPN", "5")
        link.expectAndReply("010C", "410C0C80")
        link.expectAndReply("0105", "41057D")
        link.expectAndReply("010D", "410D28")
        link.expectAndReply("010B", "410B23")
        link.expectAndReply("010F", "410F41")
        link.expectAndReply("0111", "NO DATA")
        link.expectAndReply("0114", "NO DATA")
        link.expectAndReply("0106", "NO DATA")
        link.expectAndReply("0107", "NO DATA")
        val result = init.await()
        assertEquals(Protocol.KWP_FAST, result.protocol)
        assertTrue(result.support.accepts(Signal.MIL))
        assertTrue(result.support.accepts(Signal.RPM))
        assertTrue(result.support.accepts(Signal.ECT))
        assertTrue(result.support.accepts(Signal.SPEED))
        assertTrue(result.support.accepts(Signal.MAP))
        assertTrue(result.support.accepts(Signal.IAT))
        assertFalse(result.support.accepts(Signal.TPS))
        assertNull(link.sent.tryReceive().getOrNull())
    }

    @Test
    fun keepsMilSupportWhenObdBr1EcuRejectsUnadvertisedLivePids() = runBlocking {
        val link = TestLink()
        val init = async {
            ElmInitialization.negotiate(
                elm = ElmSession(link, commandGapMs = 0),
                candidates = listOf(Protocol.KWP_FAST),
                settlePause = {},
                legacyProbe = true,
            )
        }
        link.replyInitialization(timingCommand = "ATAT0")
        link.expectAndReply("ATTP5", "OK")
        link.expectAndReply("0100", "410080000000")
        link.expectAndReply("ATDPN", "5")
        link.expectAndReply("010C", "NO DATA")
        link.expectAndReply("0105", "NO DATA")
        link.expectAndReply("010D", "NO DATA")
        val result = init.await()
        assertEquals(Protocol.KWP_FAST, result.protocol)
        assertTrue(result.support.accepts(Signal.MIL))
        assertTrue(result.support.accepts(Signal.ADAPTER_VOLTAGE))
        assertFalse(result.support.accepts(Signal.RPM))
        assertNull(link.sent.tryReceive().getOrNull())
    }

    @Test
    fun returnsNullWhenZeroBitmapHasNoRespondingSupplementalPids() = runBlocking {
        val link = TestLink()
        val init = async {
            ElmInitialization.negotiate(
                elm = ElmSession(link, commandGapMs = 0),
                candidates = listOf(Protocol.KWP_FAST, Protocol.KWP_5BAUD),
                settlePause = {},
                legacyProbe = true,
            )
        }
        link.replyInitialization(timingCommand = "ATAT0")
        link.expectAndReply("ATTP5", "OK")
        link.expectAndReply("0100", "410000000000")
        link.expectAndReply("ATDPN", "5")
        link.expectAndReply("010C", "NO DATA")
        link.expectAndReply("0105", "NO DATA")
        link.expectAndReply("010D", "NO DATA")
        link.expectAndReply("ATPC", "OK")
        link.expectAndReply("ATTP4", "OK")
        link.expectAndReply("0100", "410008100000")
        link.expectAndReply("ATDPN", "4")
        val result = init.await()
        assertEquals(Protocol.KWP_5BAUD, result.protocol)
        assertTrue(result.support.accepts(Signal.ECT))
        assertTrue(result.support.accepts(Signal.RPM))
    }

    private class TestLink : ElmLink {
        override val kind = BluetoothKind.BLE
        val sent = Channel<String>(Channel.UNLIMITED)
        private val received = Channel<ByteArray>(Channel.UNLIMITED)
        override suspend fun write(bytes: ByteArray) = sent.send(bytes.toString(Charsets.US_ASCII))
        override suspend fun read(): ByteArray = received.receive()
        override fun close() {
            sent.close()
            received.close()
        }
        fun reply(vararg chunks: String) {
            chunks.forEach { check(received.trySend(it.toByteArray(Charsets.US_ASCII)).isSuccess) }
        }
        suspend fun expectAndReply(command: String, response: String) {
            assertEquals("$command\r", sent.receive())
            reply("$response\r>")
        }
        suspend fun replyInitialization(timingCommand: String = "ATAT1") {
            expectAndReply("ATZ", "ELM327 v2.3")
            for (command in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATM0", timingCommand)) {
                expectAndReply(command, "OK")
            }
        }
    }
}
