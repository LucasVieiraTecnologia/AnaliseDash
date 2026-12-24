package br.com.paliodash.pro.domain

internal data class Instruments(
    val speed: Int?, val gps: Boolean, val rpm: Int?, val temperature: Int?, val voltage: Double?
)

internal fun VehicleHealth.instruments(gpsKmh: Int?): Instruments {
    fun HealthReading?.valid() = this?.value?.takeIf { it.isFinite() }
    val speedFromMirroredGps = speed?.source?.startsWith("GPS") == true
    val ecu = speed.valid()?.takeIf { it >= 0 && !speedFromMirroredGps }?.toInt()
    val mirroredGps = speed.valid()?.takeIf { it >= 0 && speedFromMirroredGps && !simulation }?.toInt()
    val fallback = mirroredGps ?: gpsKmh?.takeIf { !simulation && ecu == null && it >= 0 }
    return Instruments(ecu ?: fallback, fallback != null, rpm.valid()?.toInt(),
        temperature.valid()?.toInt(), voltage.valid())
}

internal fun widePanel(width: Float, fontScale: Float) =
    width >= 460f * fontScale.coerceAtLeast(1f)

internal fun gaugeFill(value: Double?, start: Int, end: Int): Float =
    value?.takeIf { it.isFinite() }?.let { ((it - start) / (end - start)).coerceIn(0.0, 1.0).toFloat() } ?: 0f

internal enum class GaugeTone { NORMAL, ATTENTION, CRITICAL }

internal fun temperatureTone(temperature: Int?): GaugeTone = when {
    temperature == null -> GaugeTone.NORMAL
    temperature >= 105 -> GaugeTone.CRITICAL
    temperature >= 100 -> GaugeTone.ATTENTION
    else -> GaugeTone.NORMAL
}

internal fun voltageTone(voltage: Double?, rpm: Int?): GaugeTone = when {
    voltage == null || !voltage.isFinite() -> GaugeTone.NORMAL
    voltage > 14.8 -> GaugeTone.CRITICAL
    rpm != null && rpm >= 400 && voltage < 12.2 -> GaugeTone.CRITICAL
    rpm != null && rpm >= 400 && voltage < 13.0 -> GaugeTone.ATTENTION
    else -> GaugeTone.NORMAL
}
