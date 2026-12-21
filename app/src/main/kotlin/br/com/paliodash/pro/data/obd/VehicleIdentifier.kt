package br.com.paliodash.pro.data.obd

import br.com.paliodash.pro.domain.VehicleIdentity

internal object VehicleIdentifier {
    private val validVin = Regex("[A-HJ-NPR-Z0-9]{17}")
    private val calToken = Regex("[A-Z0-9_.-]{4,32}")

    fun vin(reply: ElmReply): String? {
        val groups = mode09Data(reply, 2)
        val candidates = groups.map { ascii(it).filterNot(Char::isWhitespace) }.filter(validVin::matches).distinct()
        return candidates.singleOrNull()
    }

    fun calibration(reply: ElmReply): List<String> =
        mode09Data(reply, 4).flatMap { ascii(it).split(' ') }.filter(calToken::matches).distinct().take(4)

    private fun mode09Data(reply: ElmReply, pid: Int): List<List<Int>> {
        val frames = ElmParser.mode01Frames(reply, pid, response = 0x49)
            .map { it.chunked(2).map { part -> part.toInt(16) } }
            .filter { it.size > 1 }
        val complete = frames.filter { it.size >= 17 }.map { it.drop(1) }
        val partial = frames.filter { it.size < 17 }
        val numbered = mutableListOf<List<Int>>()
        var current = mutableListOf<Int>()
        var next = 1
        for (part in partial) {
            val index = part.first()
            if (index == 1) {
                if (current.isNotEmpty()) numbered += current.toList()
                current = mutableListOf()
                next = 1
            }
            if (index == next) {
                current.addAll(part.drop(1))
                next++
            } else {
                current.clear()
                next = 0
            }
        }
        if (current.isNotEmpty()) numbered += current.toList()
        return complete + numbered
    }

    private fun ascii(data: List<Int>): String =
        data.filter { it != 0 && it != 0xFF }.joinToString("") { if (it in 0x20..0x7E) it.toChar().toString() else "|" }
}

/** At most one optional OBD request per pass through the telemetry loop. */
internal class VehicleIdentification(private val protocol: String?, private val legacyBus: Boolean = false) {
    private enum class Step { SUPPORTED, VIN, CALIBRATION }

    private var step = Step.SUPPORTED
    private var calibrationSupported = true

    fun unavailable() = VehicleIdentity(null, emptyList(), protocol)

    suspend fun advance(command: suspend (String, Long) -> ElmReply?): VehicleIdentity? = when (step) {
        Step.SUPPORTED -> {
            val timeout = if (legacyBus) 4_500L else 2_000L
            val supported = command("0900", timeout)?.takeIf { it.fault == null }
                ?.let { ElmParser.supportedPids(it, 0x00, responseMode = 0x49) }
            calibrationSupported = supported == null || 0x04 in supported
            if (supported == null || 0x02 in supported) {
                step = Step.VIN
                null
            } else {
                tryCalibration()
            }
        }
        Step.VIN -> {
            val timeout = if (legacyBus) 5_000L else 2_400L
            val vin = command("0902", timeout)?.takeIf { it.fault == null }?.let(VehicleIdentifier::vin)
            if (vin != null) VehicleIdentity(vin, emptyList(), protocol) else tryCalibration()
        }
        Step.CALIBRATION -> {
            val timeout = if (legacyBus) 4_500L else 2_000L
            val ids = command("0904", timeout)?.takeIf { it.fault == null }
                ?.let(VehicleIdentifier::calibration).orEmpty()
            VehicleIdentity(null, ids, protocol)
        }
    }

    private fun tryCalibration(): VehicleIdentity? {
        if (!calibrationSupported) return unavailable()
        step = Step.CALIBRATION
        return null
    }
}

internal fun decodeFreezeFrame(reply: ElmReply, pid: Int): Double? {
    val raw = ElmParser.mode01Frames(reply, pid, response = 0x42).firstOrNull()?.chunked(2)?.map { it.toInt(16) }
        ?: return null
    if (raw.size < 2 || raw[0] != 0) return null
    return when (pid) {
        5 -> raw[1] - 40.0
        11, 13 -> raw[1].toDouble()
        12 -> if (raw.size >= 3) (raw[1] * 256 + raw[2]) / 4.0 else null
        else -> null
    }
}
