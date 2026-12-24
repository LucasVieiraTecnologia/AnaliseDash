package br.com.paliodash.pro.data.obd

import android.os.SystemClock
import br.com.paliodash.pro.domain.AdapterTarget
import br.com.paliodash.pro.domain.BluetoothKind
import br.com.paliodash.pro.domain.DiagnosticSnapshot
import java.util.Locale
import br.com.paliodash.pro.domain.MonitorState
import br.com.paliodash.pro.domain.ObdEvidence
import br.com.paliodash.pro.domain.VehicleIdentity
import br.com.paliodash.pro.domain.ObdProtocolMode
import br.com.paliodash.pro.domain.Reading
import br.com.paliodash.pro.domain.Signal
import br.com.paliodash.pro.domain.Stage
import br.com.paliodash.pro.domain.Telemetry
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

private class NoInitialPidReadingsException(val protocol: Protocol) :
    IOException("A ECU interrompeu as leituras; aguardando a ignição ou o adaptador.")

internal data class ProObdHooks(
    val identity: (suspend (VehicleIdentity) -> Unit)? = null,
    val request: () -> Long? = { null },
    val evidence: (ObdEvidence) -> Unit = {},
)

private class ProObdSession(val hooks: ProObdHooks) {
    private val blocked = mutableSetOf<String>()
    private var identificationUnavailable = false
    var lastRequest: Long? = null

    private suspend fun optional(elm: ElmSession, text: String, timeout: Long): ElmReply? {
        if (text in blocked) return null
        return try {
            val reply = elm.command(text, timeout)
            if (reply.vehicleLinkInterrupted) {
                blocked += text
                return null
            }
            reply
        } catch (e: ElmTimeout) {
            // A late prompt could corrupt the next command. The transport is reopened and remaining probes are tried.
            blocked += text
            throw e
        }
    }

    suspend fun identify(elm: ElmSession, identification: VehicleIdentification, legacyBus: Boolean = false): VehicleIdentity? {
        if (identificationUnavailable) return identification.unavailable()
        return identification.advance { name, timeout ->
            try {
                optional(elm, name, timeout)
            } catch (error: IOException) {
                // On legacy K-Line ECUs a 0900 timeout indicates Mode 09 is unsupported; avoid extra drops.
                if (legacyBus || name != "0900" || error !is ElmTimeout) identificationUnavailable = true
                throw error
            }
        }
    }

    suspend fun readCodes(elm: ElmSession, pending: Boolean, legacyBus: Boolean): Set<String>? =
        optional(elm, if (pending) "07" else "03", if (legacyBus) 4_500L else 1_900L)
            ?.let { storedCodes(it, if (pending) "47" else "43") }

    suspend fun readFreeze(elm: ElmSession, pid: Int, legacyBus: Boolean): Double? =
        optional(elm, String.format(Locale.ROOT, "02%02X00", pid), if (legacyBus) 4_500L else 1_900L)
            ?.let { decodeFreezeFrame(it, pid) }

}

internal interface ElmConnector {
    fun options(target: AdapterTarget): List<BluetoothKind>
    suspend fun open(target: AdapterTarget, kind: BluetoothKind): ElmLink
}

internal class LiveObd(
    private val connector: ElmConnector,
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    suspend fun run(
        target: AdapterTarget,
        state: (MonitorState) -> Unit,
        telemetry: (Telemetry) -> Unit,
        codes: (Set<String>?) -> Unit,
        requestedPid: () -> Int?,
        diagnostics: (DiagnosticSnapshot) -> Unit,
        hooks: ProObdHooks = ProObdHooks(),
        protocolMode: () -> ObdProtocolMode = { ObdProtocolMode.AUTO },
        preferLegacyFirst: () -> Boolean = { false },
        onTrace: (String) -> Unit = {},
    ) {
        val pro = ProObdSession(hooks)
        var transport: BluetoothKind? = null
        var preferredProtocol: Protocol? = null
        var retries = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val failures = mutableListOf<String>()
            var liveSince: Long? = null
            val options = try {
                transport?.let { listOf(it) } ?: connector.options(target)
            } catch (error: IOException) {
                failures.add(error.message ?: "Adaptador indisponível.")
                emptyList()
            }
            for (kind in options) {
                val onLive: (Protocol) -> Unit = { protocol ->
                    transport = kind
                    preferredProtocol = protocol
                    liveSince = nowMs()
                }
                val mode = protocolMode()
                val legacyFirst = preferLegacyFirst()
                val legacyProbe = legacyFirst || mode == ObdProtocolMode.KWP_FAST || mode == ObdProtocolMode.KWP_5BAUD || mode == ObdProtocolMode.ISO_9141
                val baseOrder = ElmInitialization.protocolOrder(mode, legacyFirst)
                val pinned = preferredProtocol
                var remaining = if (pinned != null) {
                    listOf(pinned) + baseOrder.filter { it != pinned }
                } else {
                    baseOrder
                }
                val retried = mutableSetOf<Protocol>()
                val timeoutOverrides = mutableMapOf<Protocol, Long>()
                var reopens = 0
                try {
                    while (true) {
                        try {
                            connectAndMonitor(
                                target = target,
                                kind = kind,
                                candidates = remaining,
                                legacyProbe = legacyProbe,
                                timeoutOverrides = timeoutOverrides,
                                state = state,
                                telemetry = telemetry,
                                codes = codes,
                                requestedPid = requestedPid,
                                diagnostics = diagnostics,
                                pro = pro,
                                onLive = onLive,
                                onTrace = onTrace,
                            )
                            break
                        } catch (timeout: ProbeTimedOut) {
                            if (liveSince != null || reopens >= MAX_PROTOCOL_REOPENS) throw timeout
                            val failed = timeout.failedProtocol
                            val retryTimeout = failed.retryTimeoutMs
                            if (retryTimeout != null && retried.add(failed)) {
                                timeoutOverrides[failed] = retryTimeout
                                remaining = listOf(failed) + remaining.filter { it != failed }
                                onTrace("--- reopen: retry ${failed.label} (${failed.atCommand}, timeout ${retryTimeout}ms) ---")
                            } else {
                                remaining = remainingAfter(remaining, failed)
                                if (remaining.isEmpty()) throw timeout
                                onTrace("--- reopen: timeout em ${failed.label}, próximo ${remaining.first().label} ---")
                            }
                            reopens++
                            // A late prompt may still be queued. Reopen a clean link for the next protocol.
                            pause(1_500)
                        } catch (silent: NoInitialPidReadingsException) {
                            if (liveSince != null || reopens >= MAX_PROTOCOL_REOPENS) throw silent
                            remaining = remainingAfter(remaining, silent.protocol)
                            if (remaining.isEmpty()) throw silent
                            onTrace("--- reopen: sem leituras em ${silent.protocol.label}, próximo ${remaining.first().label} ---")
                            reopens++
                            pause(1_500)
                        }
                    }
                } catch (error: ObdConnectionStopped) {
                    throw error
                } catch (error: IOException) {
                    failures.add("${kind.label}: ${error.message}")
                    if (transport != null) {
                        if (liveSince == null) {
                            preferredProtocol = null
                            transport = null
                        }
                        break
                    }
                }
            }

            val detail = failures.takeIf { it.isNotEmpty() }?.joinToString("\n")
                ?: "Escolha um adaptador BLE ou um dispositivo SPP pareado."
            val now = nowMs()
            if (liveSince?.let { now - it >= 60_000 } == true) retries = 0
            if (retries == MAX_RETRIES) {
                throw ObdConnectionStopped("As tentativas de conexão terminaram. $detail")
            }
            val retryDelay = INITIAL_BACKOFF shl retries
            retries++
            state(MonitorState(
                stage = Stage.RETRY,
                detail = detail,
                retryAtMs = now + retryDelay,
            ))
            pause(retryDelay)
        }
    }

    private fun remainingAfter(current: List<Protocol>, failed: Protocol): List<Protocol> {
        val index = current.indexOf(failed)
        return if (index >= 0) current.drop(index + 1) else current.drop(1)
    }

    private suspend fun connectAndMonitor(
        target: AdapterTarget,
        kind: BluetoothKind,
        candidates: List<Protocol>,
        legacyProbe: Boolean,
        timeoutOverrides: Map<Protocol, Long>,
        state: (MonitorState) -> Unit,
        telemetry: (Telemetry) -> Unit,
        codes: (Set<String>?) -> Unit,
        requestedPid: () -> Int?,
        diagnostics: (DiagnosticSnapshot) -> Unit,
        pro: ProObdSession,
        onLive: (Protocol) -> Unit,
        onTrace: (String) -> Unit,
    ) {
        state(MonitorState(stage = Stage.CONNECTING, transport = kind, detail = target.label))
        connector.open(target, kind).use { link ->
            state(MonitorState(stage = Stage.NEGOTIATING, transport = kind, detail = target.label))
            val elm = ElmSession(link, onTrace = onTrace)
            val setup = ElmInitialization.negotiate(
                elm = elm,
                candidates = candidates,
                settlePause = pause,
                legacyProbe = legacyProbe,
                timeoutOverrides = timeoutOverrides,
            )
            poll(elm, setup, legacyProbe, telemetry, codes, requestedPid, diagnostics, pro) {
                state(MonitorState(stage = Stage.LIVE, transport = kind, protocol = setup.protocol.label))
                onLive(setup.protocol)
            }
        }
    }

    private suspend fun poll(
        elm: ElmSession,
        setup: ProtocolSetup,
        legacyProbe: Boolean,
        publish: (Telemetry) -> Unit,
        codes: (Set<String>?) -> Unit,
        requestedPid: () -> Int?,
        diagnostics: (DiagnosticSnapshot) -> Unit,
        pro: ProObdSession,
        onFirstReading: () -> Unit,
    ) {
        val support = setup.support
        val legacyBus = setup.isLegacyBus
        if (legacyBus && !legacyProbe) {
            val timing = elm.command("ATAT0", 1_500)
            if (!timing.isOk && timing.fault != ElmFault.UNKNOWN_COMMAND && timing.vehicleLinkInterrupted) {
                throw IOException("A ECU perdeu a comunicação ao ajustar o tempo K-Line.")
            }
        } else if (legacyProbe && !legacyBus) {
            val timing = elm.command("ATAT1", 1_500)
            if (!timing.isOk && timing.fault != ElmFault.UNKNOWN_COMMAND && timing.vehicleLinkInterrupted) {
                throw IOException("A ECU perdeu a comunicação ao restaurar o tempo CAN.")
            }
        }
        val pidTimeoutMs = if (legacyBus) 5_500L else 2_500L
        val silenceLimitMs = if (legacyBus) 25_000L else 15_000L
        val signals = Signal.entries.filter(support::accepts)
        val ecuSignals = signals.filter { it.pid != null }
        if (ecuSignals.isEmpty()) throw IOException("A ECU não anuncia nenhum dos PIDs monitorados.")
        val immediateEcu = if (ecuSignals.any { it in INITIAL_FAST_SIGNALS }) null else ecuSignals.first()
        val keepaliveSignal = ecuSignals.minBy { it.intervalMs }.takeIf { it.intervalMs > KWP_KEEPALIVE_INTERVAL_MS }
        val readings = mutableMapOf<Signal, Reading>()
        val misses = mutableMapOf<Signal, Int>()
        val startedAt = nowMs()
        val deadline = signals.associateWithTo(mutableMapOf()) { signal ->
            startedAt + when (signal) {
                Signal.ECT -> 0L
                immediateEcu -> 0L
                Signal.RPM -> 250L
                Signal.SPEED -> 500L
                Signal.MAP -> 750L
                Signal.ADAPTER_VOLTAGE -> 1_000L
                else -> signal.intervalMs
            }
        }
        var lastEcuResponse = startedAt
        var opened = false
        var identification = pro.hooks.identity?.let { VehicleIdentification(setup.protocolId, legacyBus = legacyBus) }
        var nextConfirmed = startedAt + if (keepaliveSignal != null) 2_500L else 8_000L
        var nextPending = startedAt + if (keepaliveSignal != null) 6_000L else 18_000L
        var nextDiagnosticAt = startedAt
        var evidence = ObdEvidence()
        var inspection: Inspection? = null
        val engineOff = EngineOffTimer(speedSupported = support.accepts(Signal.SPEED))
        var priorityBurst = 0
        val advertised = support.advertised
        val raw = mutableMapOf<Int, String>()
        var nextExtraAt = startedAt + 2_000
        diagnostics(DiagnosticSnapshot(advertised, supportedPids = support.supported))
        while (true) {
            currentCoroutineContext().ensureActive()
            val earliest = signals.minBy { deadline.getValue(it) }
            val waiting = deadline.getValue(earliest) - nowMs()
            if (waiting > 0) pause(waiting)
            val dueAt = nowMs()
            val due = signals.filter { deadline.getValue(it) <= dueAt }
            val favored = due.filter { (it in PRIORITY) == (priorityBurst < 3) }
            val signal = favored.minByOrNull { deadline.getValue(it) } ?: earliest
            priorityBurst = if (signal in PRIORITY) (priorityBurst + 1).coerceAtMost(3) else 0
            val result = elm.command(signal.elmCommand(), pidTimeoutMs)
            if (result.vehicleLinkInterrupted) throw IOException("A ECU ou o adaptador perdeu a comunicação.")
            val now = nowMs()
            val value = ElmParser.decode(signal, result)
            if (signal == Signal.MIL) {
                evidence = evidence.copy(readiness = ElmParser.readiness(result), requestId = null)
                pro.hooks.evidence(evidence)
            }
            if (value != null) {
                readings[signal] = Reading(value, now)
                misses.remove(signal)
                if (signal.pid != null) {
                    lastEcuResponse = now
                    if (!opened) {
                        opened = true
                        onFirstReading()
                    }
                }
            } else {
                readings.remove(signal)
                misses[signal] = ((misses[signal] ?: 0) + 1).coerceAtMost(3)
            }
            if (now - lastEcuResponse >= silenceLimitMs) {
                if (!opened) throw NoInitialPidReadingsException(setup.protocol)
                throw IOException("A ECU interrompeu as leituras; aguardando a ignição ou o adaptador.")
            }
            val baseInterval = if (signal == keepaliveSignal) KWP_KEEPALIVE_INTERVAL_MS else signal.intervalMs
            val cooldown = if (signal !in PRIORITY && signal != keepaliveSignal && (misses[signal] ?: 0) >= 2) 15_000L else 0L
            deadline[signal] = now + maxOf(baseInterval, cooldown)
            val fresh = readings.filter { (key, reading) -> now - reading.observedAtMs <= key.maxAgeMs }
            if (!opened) continue
            publish(Telemetry(fresh))
            if (signal == Signal.SPEED && value != 0.0) engineOff.reset()
            if (signal == Signal.RPM && engineOff.observe(now, value, fresh[Signal.SPEED]?.value)) {
                throw ObdConnectionStopped("Scanner desconectado após dois minutos de RPM zero.")
            }
            val identifying = identification
            if (identifying != null) {
                val identity = pro.identify(elm, identifying, legacyBus = legacyBus)
                if (identity != null) {
                    identification = null
                    pro.hooks.identity?.invoke(identity)
                }
                continue
            }
            val manual = pro.hooks.request()?.takeIf { it != pro.lastRequest }
            if (inspection?.requestId != manual) inspection = manual?.let(::Inspection)
            val work = inspection
            if (now >= nextDiagnosticAt && (work != null || now >= minOf(nextConfirmed, nextPending))) {
                val resultAt = nowMs
                val step = work?.step ?: if (nextConfirmed <= nextPending) 0 else 1
                when (step) {
                    0 -> {
                        val found = pro.readCodes(elm, pending = false, legacyBus = legacyBus)
                        evidence = evidence.copy(confirmed = found, confirmedAtMs = resultAt(), freezeFrame = null, requestId = null)
                        nextConfirmed = resultAt() + if (found == null) NO_CODE_RESPONSE_DELAY else 90_000
                        codes(found)
                        work?.confirmed = found
                    }
                    1 -> {
                        val found = pro.readCodes(elm, pending = true, legacyBus = legacyBus)
                        evidence = evidence.copy(pending = found, pendingAtMs = resultAt(), requestId = null)
                        nextPending = resultAt() + if (found == null) NO_CODE_RESPONSE_DELAY else 120_000
                        work?.pending = found
                    }
                    else -> FREEZE_FIELDS[step - 2].let { (pid, name) ->
                        pro.readFreeze(elm, pid, legacyBus = legacyBus)?.let { work?.freeze?.put(name, it) }
                    }
                }
                if (work != null) {
                    work.step++
                    if ((work.step == 2 && work.confirmed.isNullOrEmpty()) || work.step == 2 + FREEZE_FIELDS.size) {
                        pro.lastRequest = work.requestId
                        inspection = null
                        evidence = evidence.copy(confirmed = work.confirmed, pending = work.pending,
                            freezeFrame = work.freeze.toMap().takeIf { it.isNotEmpty() }, requestId = work.requestId)
                    }
                }
                pro.hooks.evidence(evidence)
                nextDiagnosticAt = resultAt() + 500
                continue
            }
            val requested = requestedPid()?.takeIf { it in advertised }
            if (requested != null && now >= nextExtraAt) {
                val reply = elm.command(String.format(Locale.ROOT, "01%02X", requested), pidTimeoutMs)
                if (reply.vehicleLinkInterrupted) throw IOException("A ECU perdeu a comunicação durante a leitura do PID.")
                val frames = ElmParser.mode01Frames(reply, requested)
                raw[requested] = if (frames.isEmpty()) "Sem resposta válida no momento"
                else frames.distinct().joinToString(" / ") { it.chunked(2).joinToString(" ") }
                diagnostics(DiagnosticSnapshot(advertised, raw.toMap(), supportedPids = support.supported))
                nextExtraAt = nowMs() + 5_000
            }
        }
    }

    private class Inspection(val requestId: Long) {
        var step = 0
        var confirmed: Set<String>? = null
        var pending: Set<String>? = null
        val freeze = mutableMapOf<String, Double>()
    }

    private companion object {
        val FREEZE_FIELDS = listOf(5 to "ect_c", 12 to "rpm", 11 to "map_kpa", 13 to "kmh")
        const val INITIAL_BACKOFF = 10_000L
        const val MAX_RETRIES = 3
        const val MAX_PROTOCOL_REOPENS = 12
        const val NO_CODE_RESPONSE_DELAY = 300_000L
        const val KWP_KEEPALIVE_INTERVAL_MS = 3_500L
        val INITIAL_FAST_SIGNALS = setOf(Signal.ECT, Signal.RPM, Signal.SPEED, Signal.MAP)
        val PRIORITY = setOf(Signal.ECT, Signal.RPM, Signal.SPEED)
    }
}

internal class EngineOffTimer(private val speedSupported: Boolean) {
    private var since: Long? = null
    private var lastSampleAt: Long? = null

    fun reset() {
        since = null
        lastSampleAt = null
    }

    fun observe(now: Long, rpm: Double?, speed: Double?): Boolean {
        val stationary = speed == 0.0 || (speed == null && !speedSupported)
        if (rpm != 0.0 || !stationary) {
            reset()
            return false
        }
        val last = lastSampleAt
        val start = if (last != null && now - last in 0..Signal.RPM.maxAgeMs) since ?: now else now
        since = start
        lastSampleAt = now
        return now - start >= 120_000
    }
}

private val ElmReply.vehicleLinkInterrupted: Boolean
    get() = fault == ElmFault.UNABLE_TO_CONNECT || fault == ElmFault.INIT_FAILED || fault == ElmFault.STOPPED
