package br.com.paliodash.pro.data.obd

import br.com.paliodash.pro.domain.ObdProtocolMode
import br.com.paliodash.pro.domain.Signal
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.delay

internal enum class Protocol(
    val atCommand: String,
    val label: String,
    val probeTimeoutMs: Long,
    val legacyBus: Boolean,
    val retryTimeoutMs: Long? = null,
) {
    AUTO("ATTP0", "Automático", 16_000L, false),
    KWP_FAST("ATTP5", "ISO 14230-4 KWP rápido", 8_000L, true, retryTimeoutMs = 12_000L),
    KWP_5BAUD("ATTP4", "ISO 14230-4 KWP 5-baud", 12_000L, true, retryTimeoutMs = 20_000L),
    ISO_9141("ATTP3", "ISO 9141-2", 12_000L, true, retryTimeoutMs = 20_000L),
    CAN_11_500("ATTP6", "CAN 11 bits 500 kbps", 5_000L, false),
    CAN_29_500("ATTP7", "CAN 29 bits 500 kbps", 5_000L, false),
    CAN_11_250("ATTP8", "CAN 11 bits 250 kbps", 5_000L, false),
    CAN_29_250("ATTP9", "CAN 29 bits 250 kbps", 5_000L, false),
    J1850_VPW("ATTP2", "SAE J1850 VPW", 6_000L, true),
    J1850_PWM("ATTP1", "SAE J1850 PWM", 6_000L, true),
}

internal class ProbeTimedOut(val failedProtocol: Protocol, cause: ElmTimeout) : IOException(cause.message, cause)

internal object ElmInitialization {
    fun protocolOrder(
        mode: ObdProtocolMode = ObdProtocolMode.AUTO,
        preferLegacyFirst: Boolean = false,
    ): List<Protocol> = when (mode) {
        ObdProtocolMode.AUTO -> if (preferLegacyFirst) {
            listOf(
                Protocol.KWP_FAST,
                Protocol.KWP_5BAUD,
                Protocol.ISO_9141,
                Protocol.AUTO,
                Protocol.CAN_11_500,
                Protocol.CAN_29_500,
                Protocol.CAN_11_250,
                Protocol.CAN_29_250,
                Protocol.J1850_VPW,
                Protocol.J1850_PWM,
            )
        } else {
            listOf(
                Protocol.AUTO,
                Protocol.KWP_FAST,
                Protocol.KWP_5BAUD,
                Protocol.ISO_9141,
                Protocol.CAN_11_500,
                Protocol.CAN_29_500,
                Protocol.CAN_11_250,
                Protocol.CAN_29_250,
                Protocol.J1850_VPW,
                Protocol.J1850_PWM,
            )
        }
        ObdProtocolMode.KWP_FAST -> listOf(Protocol.KWP_FAST, Protocol.KWP_5BAUD, Protocol.ISO_9141, Protocol.AUTO)
        ObdProtocolMode.KWP_5BAUD -> listOf(Protocol.KWP_5BAUD, Protocol.KWP_FAST, Protocol.ISO_9141, Protocol.AUTO)
        ObdProtocolMode.ISO_9141 -> listOf(Protocol.ISO_9141, Protocol.KWP_5BAUD, Protocol.KWP_FAST, Protocol.AUTO)
        ObdProtocolMode.CAN_500 -> listOf(Protocol.CAN_11_500, Protocol.CAN_29_500, Protocol.AUTO)
        ObdProtocolMode.CAN_250 -> listOf(Protocol.CAN_11_250, Protocol.CAN_29_250, Protocol.AUTO)
    }

    private suspend fun configure(elm: ElmSession, legacyProbe: Boolean = false) {
        val reset = elm.command("ATZ", 5_000)
        if (reset.lines.isEmpty() || reset.fault != null) {
            throw IOException("O adaptador não respondeu corretamente à reinicialização ELM.")
        }
        val firstEchoOff = elm.command("ATE0", 1_500)
        if (!firstEchoOff.isOk) {
            // Some BLE ELM clones leave a residual boot banner byte right after ATZ.
            val retryEchoOff = elm.command("ATE0", 1_500)
            if (!retryEchoOff.isOk) throw IOException("O adaptador recusou ATE0.")
        }
        for (command in listOf("ATL0", "ATS0", "ATH0")) {
            requireOk(elm, command)
        }
        val timingCommand = if (legacyProbe) "ATAT0" else "ATAT1"
        for (optional in listOf("ATM0", timingCommand)) {
            val reply = elm.command(optional, 1_500)
            if (!reply.isOk && reply.fault != ElmFault.UNKNOWN_COMMAND) {
                throw IOException("O adaptador recusou $optional.")
            }
        }
    }

    suspend fun negotiate(elm: ElmSession, forceKwp: Boolean = false): ProtocolSetup =
        negotiate(
            elm = elm,
            candidates = if (forceKwp) protocolOrder().drop(1) else protocolOrder(),
            settlePause = {},
            legacyProbe = forceKwp,
        )

    suspend fun negotiate(
        elm: ElmSession,
        candidates: List<Protocol>,
        settlePause: suspend (Long) -> Unit = { delay(it) },
        legacyProbe: Boolean = false,
        timeoutOverrides: Map<Protocol, Long> = emptyMap(),
    ): ProtocolSetup {
        val plan = candidates.ifEmpty { protocolOrder() }
        configure(elm, legacyProbe = legacyProbe)
        for ((index, protocol) in plan.withIndex()) {
            if (index > 0) {
                elm.command("ATPC", 1_500)
                // ISO 14230 W5 bus-idle pause so K-Line ECUs reset cleanly before the next init pulse.
                settlePause(1_200)
            }
            val timeoutMs = timeoutOverrides[protocol] ?: protocol.probeTimeoutMs
            elm.trace("--- tentativa ${index + 1}/${plan.size}: ${protocol.label} (${protocol.atCommand}, timeout ${timeoutMs}ms) ---")
            probe(elm, protocol, timeoutMs)?.let { return it }
        }
        throw IOException("A ECU não respondeu aos PIDs OBD. Confira se a ignição está ligada (painel aceso).")
    }

    private suspend fun requireOk(elm: ElmSession, command: String) {
        val result = elm.command(command, 1_500)
        if (!result.isOk) throw IOException("O adaptador recusou $command.")
    }

    private suspend fun probe(
        elm: ElmSession,
        protocol: Protocol,
        timeoutMs: Long = protocol.probeTimeoutMs,
    ): ProtocolSetup? {
        requireOk(elm, protocol.atCommand)
        val explicitProtocol = protocol != Protocol.AUTO
        return try {
            val reply = elm.command(
                "0100",
                timeoutMs,
                tolerateBusError = explicitProtocol,
                tolerateCanError = true,
            )
            when (reply.fault) {
                ElmFault.UNABLE_TO_CONNECT,
                ElmFault.INIT_FAILED,
                ElmFault.STOPPED,
                ElmFault.DATA_ERROR,
                ElmFault.CAN_ERROR,
                ElmFault.BUS_ERROR,
                -> return null
                else -> Unit
            }
            val protocolId = elm.command(
                "ATDPN",
                1_500,
                tolerateBusError = explicitProtocol,
                tolerateCanError = true,
            ).lines.firstOrNull { standardProtocol.matches(it) }
            val legacyDetected = protocol.legacyBus || protocolId?.lastOrNull() in legacyProtocolIds
            val first = ElmParser.supportedPids(reply, 0x00)
            val support = if (first != null) {
                val bitmap = readBitmap(elm, first, if (legacyDetected) 5_000L else 2_500L)
                val merged = if (bitmap.supported.any { it in coreGaugePids }) {
                    bitmap.supported
                } else {
                    bitmap.supported + probeSupplementalPids(elm, explicitProtocol, legacyDetected)
                }
                if (Signal.entries.none { it.pid != null && it.pid in merged }) return null
                PidSupport(merged, hasBitmap = true)
            } else {
                val verified = listOf(Signal.RPM, Signal.SPEED, Signal.ECT).filter { signal ->
                    ElmParser.decode(
                        signal,
                        elm.command(
                            signal.elmCommand(),
                            4_500,
                            tolerateBusError = explicitProtocol,
                            tolerateCanError = true,
                        ),
                    ) != null
                }.mapNotNull { it.pid }.toSet()
                if (verified.isEmpty()) return null
                PidSupport(verified, hasBitmap = false)
            }
            ProtocolSetup(protocol, support, protocolId)
        } catch (timeout: ElmTimeout) {
            throw ProbeTimedOut(protocol, timeout)
        }
    }

    private suspend fun probeSupplementalPids(
        elm: ElmSession,
        explicitProtocol: Boolean,
        legacyDetected: Boolean,
    ): Set<Int> {
        val pidTimeout = if (legacyDetected) 3_500L else 2_500L
        val found = mutableSetOf<Int>()
        for (signal in primarySupplementalSignals) {
            val reply = elm.command(
                signal.elmCommand(),
                pidTimeout,
                tolerateBusError = explicitProtocol,
                tolerateCanError = true,
            )
            if (reply.abortsProbe()) return found
            if (ElmParser.decode(signal, reply) != null) signal.pid?.let(found::add)
        }
        if (found.isNotEmpty()) {
            for (signal in extendedSupplementalSignals) {
                val reply = elm.command(
                    signal.elmCommand(),
                    pidTimeout,
                    tolerateBusError = explicitProtocol,
                    tolerateCanError = true,
                )
                if (reply.abortsProbe()) return found
                if (ElmParser.decode(signal, reply) != null) signal.pid?.let(found::add)
            }
        }
        return found
    }

    private fun ElmReply.abortsProbe(): Boolean =
        fault in setOf(
            ElmFault.UNABLE_TO_CONNECT,
            ElmFault.INIT_FAILED,
            ElmFault.STOPPED,
            ElmFault.BUS_ERROR,
            ElmFault.CAN_ERROR,
        )

    private suspend fun readBitmap(elm: ElmSession, first: Set<Int>, timeoutMs: Long): PidSupport {
        val supported = first.toMutableSet()
        for (page in 0x20..0xE0 step 0x20) {
            if (page !in supported) break
            val command = String.format(Locale.ROOT, "01%02X", page)
            val pagePids = ElmParser.supportedPids(elm.command(command, timeoutMs), page) ?: break
            supported.addAll(pagePids)
        }
        return PidSupport(supported)
    }

    private val coreGaugePids = setOf(0x05, 0x0C, 0x0D)
    private val primarySupplementalSignals = listOf(Signal.RPM, Signal.ECT, Signal.SPEED)
    private val extendedSupplementalSignals = listOf(
        Signal.MAP,
        Signal.IAT,
        Signal.TPS,
        Signal.LAMBDA_B1S1,
        Signal.STFT,
        Signal.LTFT,
    )
    private val standardProtocol = Regex("A?[0-9A-C]")
    internal val legacyProtocolIds = setOf('1', '2', '3', '4', '5')
}

internal data class ProtocolSetup(val protocol: Protocol, val support: PidSupport, val protocolId: String?) {
    val isLegacyBus: Boolean
        get() = protocol.legacyBus || protocolId?.lastOrNull() in ElmInitialization.legacyProtocolIds
}

internal data class PidSupport(val supported: Set<Int>, val hasBitmap: Boolean = true) {
    val advertised: Set<Int> get() = if (hasBitmap) {
        supported.filterTo(sortedSetOf()) { it % 0x20 != 0 && it <= 0xFF }
    } else emptySet()

    fun accepts(signal: Signal): Boolean = signal.pid == null || signal.pid in supported
}

internal fun Signal.elmCommand(): String =
    pid?.let { String.format(Locale.ROOT, "01%02X", it) } ?: "ATRV"
