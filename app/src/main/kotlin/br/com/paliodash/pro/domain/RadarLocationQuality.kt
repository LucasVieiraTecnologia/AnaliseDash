package br.com.paliodash.pro.domain

internal const val RADAR_FIX_MAX_AGE_MS = 5_000L
internal const val RADAR_FIX_MAX_ERROR_METERS = 35f

internal enum class RadarFixQuality { IGNORE, IMPRECISE, USABLE }

internal fun assessRadarFix(
    nowMillis: Long,
    fixMillis: Long,
    accuracyMeters: Float?,
    provider: String,
    activeProvider: String?,
    lastUsableMillis: Long,
    isSatelliteProvider: Boolean,
): RadarFixQuality {
    if (nowMillis - fixMillis !in 0..RADAR_FIX_MAX_AGE_MS || fixMillis <= lastUsableMillis) {
        return RadarFixQuality.IGNORE
    }
    val activeIsFresh = lastUsableMillis != 0L && nowMillis - lastUsableMillis in 0..RADAR_FIX_MAX_AGE_MS
    if (accuracyMeters == null || accuracyMeters !in 0f..RADAR_FIX_MAX_ERROR_METERS) {
        return if (activeIsFresh) RadarFixQuality.IGNORE else RadarFixQuality.IMPRECISE
    }
    if (activeIsFresh && provider != activeProvider && !isSatelliteProvider) return RadarFixQuality.IGNORE
    return RadarFixQuality.USABLE
}
