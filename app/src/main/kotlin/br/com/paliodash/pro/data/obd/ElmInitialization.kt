package br.com.paliodash.pro.data.obd

import br.com.paliodash.pro.domain.Signal
import java.io.IOException
import java.util.Locale

internal enum class Protocol(val atCommand: String, val label: String) {
    AUTO("ATTP0", "Automático"),
    KWP_FAST("ATTP5", "ISO 14230-4 KWP rápido"),
}

internal class ProbeTimedOut(cause: ElmTimeout) : IOException(cause.message, cause)

internal object ElmInitialization {
    private suspend fun configure(elm: ElmSession) {
        val reset = elm.command("ATZ", 4_000)
        if (reset.lines.isEmpty() || reset.fault != null) {
            throw IOException("O adaptador não respondeu corretamente à reinicialização ELM.")
        }
        for (command in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATM0")) {
            requireOk(elm, command)
        }
        val timing = elm.command("ATAT1", 1_500)
        if (!timing.isOk && timing.fault != ElmFault.UNKNOWN_COMMAND) {
            throw IOException("O adaptador recusou ATAT1.")
        }
    }

    suspend fun negotiate(elm: ElmSession, forceKwp: Boolean): ProtocolSetup {
        configure(elm)
        if (!forceKwp) {
            probe(elm, Protocol.AUTO)?.let { return it }
            requireOk(elm, "ATPC")
        }
        return probe(elm, Protocol.KWP_FAST)
            ?: throw IOException("A ECU não respondeu aos PIDs OBD (automático/KWP rápido).")
    }

    private suspend fun requireOk(elm: ElmSession, command: String) {
        val result = elm.command(command, 1_500)
        if (!result.isOk) throw IOException("O adaptador recusou $command.")
    }

    private suspend fun probe(elm: ElmSession, protocol: Protocol): ProtocolSetup? {
        requireOk(elm, protocol.atCommand)
        val reply = try {
            elm.command("0100", 11_000)
        } catch (timeout: ElmTimeout) {
            if (protocol == Protocol.AUTO) throw ProbeTimedOut(timeout)
            throw timeout
        }
        when (reply.fault) {
            ElmFault.UNABLE_TO_CONNECT, ElmFault.INIT_FAILED -> return null
            ElmFault.STOPPED -> throw IOException("O adaptador interrompeu a negociação com a ECU.")
            else -> Unit
        }
        val protocolId = elm.command("ATDPN", 1_300).lines.firstOrNull { standardProtocol.matches(it) }
        if (protocolId?.last() !in protocolsWithoutIsoWakeup) {
            // Once the link closes, the adapter must not keep the ISO session open on its own.
            val wakeup = elm.command("ATSW00", 1_500)
            if (!wakeup.isOk) throw ObdConnectionStopped("O adaptador não confirmou a desativação das mensagens periódicas.")
        }
        val first = ElmParser.supportedPids(reply, 0x00)
        val support = if (first != null) readBitmap(elm, first) else {
            val verified = listOf(Signal.RPM, Signal.SPEED, Signal.ECT).filter { signal ->
                ElmParser.decode(signal, elm.command(signal.elmCommand(), 2_500)) != null
            }.mapNotNull { it.pid }.toSet()
            if (verified.isEmpty()) return null
            PidSupport(verified, hasBitmap = false)
        }
        return ProtocolSetup(protocol, support, protocolId)
    }

    private suspend fun readBitmap(elm: ElmSession, first: Set<Int>): PidSupport {
        val supported = first.toMutableSet()
        for (page in 0x20..0xE0 step 0x20) {
            if (page !in supported) break
            val command = String.format(Locale.ROOT, "01%02X", page)
            val pagePids = ElmParser.supportedPids(elm.command(command, 2_500), page) ?: break
            supported.addAll(pagePids)
        }
        return PidSupport(supported)
    }

    private val standardProtocol = Regex("A?[1-9]")
    private val protocolsWithoutIsoWakeup = setOf('1', '2', '6', '7', '8', '9')
}

internal data class ProtocolSetup(val protocol: Protocol, val support: PidSupport, val protocolId: String?)
internal data class PidSupport(val supported: Set<Int>, val hasBitmap: Boolean = true) {
    val advertised: Set<Int> get() = if (hasBitmap) {
        supported.filterTo(sortedSetOf()) { it % 0x20 != 0 && it <= 0xFF }
    } else emptySet()

    fun accepts(signal: Signal): Boolean = signal.pid == null || signal.pid in supported
}

internal fun Signal.elmCommand(): String =
    pid?.let { String.format(Locale.ROOT, "01%02X", it) } ?: "ATRV"
