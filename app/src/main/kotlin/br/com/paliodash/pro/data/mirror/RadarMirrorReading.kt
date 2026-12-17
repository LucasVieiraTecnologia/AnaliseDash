package br.com.paliodash.pro.data.mirror

import kotlinx.serialization.Serializable

@Serializable
internal enum class RadarFixIssue { SEARCHING, IMPRECISE, LOCATION_OFF, PERMISSION, UNAVAILABLE, CATALOG }

@Serializable
internal data class RadarMirrorReading(
    val gpsReady: Boolean,
    val speedKmh: Int? = null,
    val pointId: String? = null,
    val distanceMeters: Int? = null,
    val fixIssue: RadarFixIssue? = null,
) {
    fun isValid(): Boolean =
        (fixIssue == null || !gpsReady) &&
            (gpsReady || (speedKmh == null && pointId == null)) &&
            (speedKmh == null || speedKmh in 0..500) &&
            (pointId == null) == (distanceMeters == null) &&
            (pointId == null || pointId.length in 1..32) &&
            (distanceMeters == null || distanceMeters in 1..550)
}
