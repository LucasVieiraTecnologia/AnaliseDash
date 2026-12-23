package br.com.paliodash.pro.data.obd

import br.com.paliodash.pro.domain.BluetoothKind
import br.com.paliodash.pro.domain.Signal
import java.io.Closeable
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

interface ElmLink : Closeable {
    val kind: BluetoothKind
    suspend fun write(bytes: ByteArray)
    suspend fun read(): ByteArray
}

class ElmTimeout(command: String) : IOException("Tempo esgotado em $command")

enum class ElmFault {
    NO_DATA, STOPPED, UNABLE_TO_CONNECT, INIT_FAILED, BUS_ERROR, CAN_ERROR, BUFFER_FULL, DATA_ERROR, LOW_VOLTAGE_RESET,
    UNKNOWN_COMMAND,
}

internal class ObdConnectionStopped(message: String) : IOException(message)

data class ElmReply(val lines: List<String>, val fault: ElmFault?) {
    val isOk: Boolean get() = fault == null && lines.any { it == "OK" }
}

object ElmParser {
    private val space = Regex("\\s+")
    private val searching = Regex("^SEARCHING\\.*\\s*")
    private val busInitOk = Regex("^BUS\\s*INIT:?\\s*\\.*\\s*OK\\s*")
    private val lineIndex = Regex("^[0-9A-F]{1,2}:")
    private val voltage = Regex("^(\\d+(?:[.,]\\d+)?)\\s*V$")
    private val hexBytes = Regex("(?:[0-9A-F]{2})+")
    private val obdResponseFrame = Regex("^4[1-9][0-9A-F]{2,}$")

    fun parse(command: String, raw: String): ElmReply {
        val echo = command.replace(space, "")
        val lines = raw.uppercase(Locale.ROOT).lineSequence()
            .map { it.trim().replaceFirst(searching, "").replaceFirst(busInitOk, "").trim() }
            .filter { it.isNotEmpty() && it.replace(space, "") != echo }
            .filterNot { it.startsWith("BUS INIT") && it.endsWith("OK") && !it.endsWith("NOT OK") }
            .filterNot { it.startsWith("BUS INIT") && !it.contains("ERROR") && !it.endsWith("NOT OK") && it.trimEnd('.', ' ', ':') == "BUS INIT" }
            .toList()
        val hasValidFrame = hasValidObdFrame(lines)
        val fault = when {
            lines.any { it.contains("LV RESET") } -> ElmFault.LOW_VOLTAGE_RESET
            lines.any { it.contains("BUS ERROR") } -> ElmFault.BUS_ERROR
            lines.any { it.contains("CAN ERROR") } -> ElmFault.CAN_ERROR
            lines.any { it.contains("BUFFER FULL") } -> ElmFault.BUFFER_FULL
            lines.any { it.contains("UNABLE TO CONNECT") } -> ElmFault.UNABLE_TO_CONNECT
            lines.any { it.contains("STOPPED") } -> ElmFault.STOPPED
            lines.any {
                (it.startsWith("BUS INIT") && (it.contains("ERROR") || it.endsWith("NOT OK"))) ||
                    it.contains("BUS BUSY") ||
                    it.contains("FB ERROR")
            } -> ElmFault.INIT_FAILED
            !hasValidFrame && lines.any { it.contains("DATA ERROR") || it == "<DATA ERROR" || it.contains("RX ERROR") } -> ElmFault.DATA_ERROR
            !hasValidFrame && lines.any { it.contains("NO DATA") } -> ElmFault.NO_DATA
            lines.any { it == "?" } -> ElmFault.UNKNOWN_COMMAND
            else -> null
        }
        return ElmReply(lines, fault)
    }

    private fun hasValidObdFrame(lines: List<String>): Boolean = lines.any { line ->
        val compact = line.replace(space, "").replaceFirst(lineIndex, "")
        obdResponseFrame.matches(compact)
    }

    fun mode01Payload(reply: ElmReply, pid: Int, byteCount: Int): List<Int>? =
        mode01Frames(reply, pid).firstOrNull { it.length >= byteCount * 2 }
            ?.take(byteCount * 2)?.chunked(2)?.map { it.toInt(16) }

    fun mode01Frames(reply: ElmReply, pid: Int, response: Int = 0x41): List<String> =
        framePayload(reply, String.format(Locale.ROOT, "%02X%02X", response, pid))

    internal fun framePayload(reply: ElmReply, prefix: String, allowEmpty: Boolean = false): List<String> {
        val frames = mutableListOf<String>()
        var expectedHex = 0
        var nextIndex = 0
        val segmented = StringBuilder()
        for (line in reply.lines) {
            val compact = line.replace(space, "")
            val colon = compact.indexOf(':')
            if (colon > 0 && expectedHex > 0) {
                val index = compact.take(colon).toIntOrNull(16)
                val fragment = compact.substring(colon + 1)
                if (index != (nextIndex % 16) || !hexBytes.matches(fragment)) {
                    expectedHex = 0
                    continue
                }
                segmented.append(fragment)
                nextIndex++
                if (segmented.length >= expectedHex) {
                    val data = segmented.substring(0, expectedHex)
                    if (data.startsWith(prefix)) frames += data.drop(prefix.length)
                    expectedHex = 0
                }
            } else {
                expectedHex = 0
                val data = compact.replaceFirst(lineIndex, "")
                if (data.startsWith(prefix) && (allowEmpty || data.length > prefix.length) && hexBytes.matches(data)) {
                    frames += data.drop(prefix.length)
                } else if (colon < 0 && data.length in 3..4 && !data.startsWith(prefix)) {
                    val length = data.toIntOrNull(16)
                    if (length != null && length in 3..1_024) {
                        expectedHex = length * 2
                        nextIndex = 0
                        segmented.clear()
                    }
                }
            }
        }
        return frames
    }

    fun supportedPids(reply: ElmReply, base: Int, responseMode: Int = 0x41): Set<Int>? {
        val masks = mode01Frames(reply, base, responseMode).filter { it.length >= 8 }
            .map { it.take(8).chunked(2).map { byte -> byte.toInt(16) } }
        if (masks.isEmpty()) return null
        return (0 until 32).filter { bit ->
            masks.any { it[bit / 8] and (0x80 ushr (bit % 8)) != 0 }
        }.mapTo(mutableSetOf()) { base + it + 1 }
    }

    fun readiness(reply: ElmReply): String? {
        val payload = mode01Payload(reply, 0x01, 4) ?: return null
        val continuous = payload[1] and 0x07
        val continuousPending = (payload[1] shr 4) and continuous
        val periodic = payload[2]
        val periodicPending = payload[3] and periodic
        val supported = continuous.countOneBits() + periodic.countOneBits()
        if (supported == 0) return "ECU sem monitores anunciados"
        val completed = supported - continuousPending.countOneBits() - periodicPending.countOneBits()
        return "$completed de $supported concluídos"
    }

    fun decode(signal: Signal, reply: ElmReply): Double? {
        val pid = signal.pid ?: return reply.lines.firstNotNullOfOrNull { line ->
            voltage.matchEntire(line)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
        }
        val payload = mode01Payload(reply, pid, signal.bytes) ?: return null
        val a = payload[0]
        return when (signal) {
            Signal.MIL -> if (a and 0x80 == 0) 0.0 else 1.0
            Signal.ECT, Signal.IAT, Signal.AMBIENT, Signal.OIL_TEMP -> a - 40.0
            Signal.RPM -> (a * 256 + payload[1]) / 4.0
            Signal.SPEED, Signal.MAP, Signal.BAROMETER -> a.toDouble()
            Signal.LOAD, Signal.TPS, Signal.FUEL_LEVEL -> a * 100.0 / 255
            Signal.ADVANCE -> a / 2.0 - 64
            Signal.STFT, Signal.LTFT -> (a - 128) * 100.0 / 128
            Signal.ECU_VOLTAGE -> (a * 256 + payload[1]) / 1_000.0
            Signal.RUNTIME -> (a * 256 + payload[1]).toDouble()
            Signal.MAF -> (a * 256 + payload[1]) / 100.0
            Signal.FUEL_RATE -> (a * 256 + payload[1]) / 20.0
            Signal.ENGINE_TORQUE -> a - 125.0
            Signal.LAMBDA_B1S1 -> a / 200.0
            Signal.FUEL_LOOP -> a.toDouble()
            Signal.ADAPTER_VOLTAGE -> error("ATRV não é um PID")
        }
    }
}

/** One request owns the transport until the ELM prompt. A failed exchange invalidates the stream. */
internal class ElmSession(
    private val link: ElmLink,
    private val commandGapMs: Long = 250,
    private val onTrace: (String) -> Unit = {},
) {
    private val commandLock = Mutex()
    private var synchronized = true
    private var sent = false

    suspend fun command(
        text: String,
        timeoutMs: Long,
        tolerateBusError: Boolean = false,
        tolerateCanError: Boolean = false,
    ): ElmReply = commandLock.withLock {
        require(text in allowedCommands || mode01.matches(text)) { "Comando fora do diagnóstico de leitura." }
        check(synchronized) { "Sessão ELM requer nova conexão" }
        if (sent) delay(commandGapMs)
        sent = true
        synchronized = false
        val reply = withTimeoutOrNull(timeoutMs) {
            link.write("$text\r".toByteArray(Charsets.US_ASCII))
            ElmParser.parse(text, readPrompt())
        } ?: run {
            recordTrace(text, "TIMEOUT (${timeoutMs}ms)")
            throw ElmTimeout(text)
        }
        recordTrace(text, reply.lines.joinToString(" | ").ifBlank { "(vazio)" })
        when (reply.fault) {
            ElmFault.LOW_VOLTAGE_RESET -> throw ObdConnectionStopped("O adaptador reiniciou por baixa tensão.")
            ElmFault.BUS_ERROR -> if (!tolerateBusError) {
                throw ObdConnectionStopped("O adaptador indicou erro no barramento do veículo.")
            }
            ElmFault.CAN_ERROR -> if (!tolerateCanError) {
                throw ObdConnectionStopped("O adaptador indicou erro no barramento CAN do veículo.")
            }
            ElmFault.BUFFER_FULL -> throw ObdConnectionStopped("O adaptador sinalizou que o buffer de comunicação encheu.")
            else -> Unit
        }
        synchronized = true
        reply
    }

    internal fun trace(message: String) {
        onTrace(message)
    }

    private fun recordTrace(command: String, response: String) {
        if (command == "0902") return
        val compact = response.take(72)
        onTrace("$command -> $compact")
    }

    private suspend fun readPrompt(): String {
        val frame = StringBuilder()
        while (true) {
            val bytes = link.read()
            for (byte in bytes) {
                val next = byte.toInt().and(0xFF)
                if (next == '>'.code) return frame.toString()
                if (next in 0x20..0x7E || next == '\r'.code || next == '\n'.code || next == '\t'.code) {
                    if (frame.length == 8_192) throw IOException("Resposta ELM acima do limite")
                    frame.append(next.toChar())
                }
            }
        }
    }

    private companion object {
        val mode01 = Regex("01[0-9A-F]{2}")
        val allowedCommands = setOf(
            "ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATAT0", "ATAT1", "ATM0",
            "ATTP0", "ATTP1", "ATTP2", "ATTP3", "ATTP4", "ATTP5", "ATTP6", "ATTP7", "ATTP8", "ATTP9", "ATTPA",
            "ATPC", "ATDP", "ATDPN", "ATRV",
            "03", "07", "0900", "0902", "0904", "020500", "020B00", "020C00", "020D00",
        )
    }
}

/** Mode 03 with headers disabled. CAN carries a count byte; legacy frames carry code pairs. */
internal fun storedCodes(reply: ElmReply, mode: String = "43"): Set<String>? {
    val frames = ElmParser.framePayload(reply, mode, allowEmpty = true)
    if (frames.isEmpty()) return null
    val codes = mutableSetOf<String>()
    for (frame in frames) {
        val bytes = frame.chunked(2).map { it.toInt(16) }
        val pairs = if (bytes.size % 2 == 1) {
            val count = bytes.first()
            if (count > (bytes.size - 1) / 2) return null
            bytes.drop(1).take(count * 2)
        } else bytes
        for (pair in pairs.chunked(2)) {
            val (a, b) = pair
            if (a == 0 && b == 0) continue
            codes += String.format(Locale.ROOT, "%c%d%01X%02X", "PCBU"[a shr 6], (a shr 4) and 3, a and 15, b)
        }
    }
    return codes
}
