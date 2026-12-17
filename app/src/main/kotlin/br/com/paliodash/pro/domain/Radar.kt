package br.com.paliodash.pro.domain

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class RadarType(val label: String, val voiceLabel: String) {
    SPEED("Radar de velocidade", "Radar de velocidade à frente"),
    SIGNAL("Fiscalização de semáforo", "Fiscalização de semáforo à frente"),
    BUS_LANE("Fiscalização de faixa exclusiva", "Fiscalização de faixa exclusiva à frente"),
    TURN("Fiscalização de conversão", "Fiscalização de conversão à frente"),
}

internal data class RadarPoint(
    val id: String,
    val latitude: Double,
    val longitude: Double,
    val type: RadarType,
    val address: String,
    val direction: String?,
    val limitKmh: Int?,
)

internal data class RadarFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val speedMps: Double?,
    val heading: Double?,
    val elapsedMillis: Long,
)

internal data class RadarApproach(val point: RadarPoint, val distanceMeters: Int, val speedKmh: Int?) {
    val overLimit: Boolean
        get() = point.limitKmh?.let { speedKmh != null && speedKmh > it } ?: false
}

internal class RadarTracker(private val points: List<RadarPoint>) {
    private var headingAnchor: RadarFix? = null
    private var inferredCourse: Double? = null
    private val recentFixes = ArrayDeque<RadarFix>()
    private val announced = mutableListOf<RadarPoint>()
    private var lastAnnouncement = -8_000L

    fun clearTrack() {
        headingAnchor = null
        inferredCourse = null
        recentFixes.clear()
    }

    fun update(fix: RadarFix): RadarApproach? {
        if (!fix.accuracyMeters.isFinite() || fix.accuracyMeters !in 0.0..35.0 ||
            fix.latitude !in -90.0..90.0 || fix.longitude !in -180.0..180.0) {
            clearTrack()
            return null
        }
        announced.removeAll { point ->
            offset(fix.latitude, fix.longitude, point.latitude, point.longitude).distance > 750.0
        }
        if (fix.speedMps != null && fix.speedMps < 2.5) {
            clearTrack()
            return null
        }
        if (recentFixes.lastOrNull()?.let { fix.elapsedMillis <= it.elapsedMillis } == true) return null
        while (recentFixes.firstOrNull()?.let { fix.elapsedMillis - it.elapsedMillis > 5_000 } == true) {
            recentFixes.removeFirst()
        }
        val previous = recentFixes.firstOrNull()
        val recent = recentFixes.lastOrNull { fix.elapsedMillis - it.elapsedMillis >= MINIMUM_INTERVAL_MS }
        recentFixes.addLast(fix)
        val heading = course(fix) ?: return null
        if (previous == null || recent == null) return null
        val minimumProgress = distanceUncertainty(previous, fix)
        val recentUncertainty = distanceUncertainty(recent, fix)

        val speed = fix.speedMps?.times(3.6)?.roundToInt()
        val range = ((fix.speedMps ?: 14.0) * 21).coerceIn(220.0, 550.0)
        var best: RadarApproach? = null
        var bestScore = Double.POSITIVE_INFINITY
        val headingRad = Math.toRadians(heading)
        val headingEast = sin(headingRad)
        val headingNorth = cos(headingRad)
        for (point in points) {
            val north = (point.latitude - fix.latitude) * 111_195.0
            if (abs(north) > range) continue
            val east = (point.longitude - fix.longitude) * 111_195.0 * cos(Math.toRadians((point.latitude + fix.latitude) / 2))
            if (abs(east) > range) continue
            val distance = hypot(east, north)
            if (distance !in 12.0..range) continue
            val ahead = east * headingEast + north * headingNorth
            val side = abs(east * headingNorth - north * headingEast)
            if (ahead < 12.0 || side > minOf(42.0, 10.0 + ahead * 0.20)) continue
            val previousDistance = offset(previous.latitude, previous.longitude, point.latitude, point.longitude).distance
            if (previousDistance - distance < minimumProgress) continue
            if (recent !== previous) {
                val recentDistance = offset(recent.latitude, recent.longitude, point.latitude, point.longitude).distance
                if (distance - recentDistance > recentUncertainty) continue
            }
            val score = distance + side * 1.5 + if (point.type == RadarType.SPEED) 0 else 25
            if (score < bestScore) {
                bestScore = score
                best = RadarApproach(point, distance.roundToInt(), speed)
            }
        }
        return best
    }

    private fun distanceUncertainty(first: RadarFix, second: RadarFix): Double =
        maxOf(8.0, (first.accuracyMeters + second.accuracyMeters) * 0.5)

    private fun course(fix: RadarFix): Double? {
        val anchor = headingAnchor
        val elapsed = anchor?.let { fix.elapsedMillis - it.elapsedMillis }
        if (fix.heading != null || anchor == null || elapsed == null || elapsed > 8_000) {
            headingAnchor = fix
            inferredCourse = null
            return fix.heading
        }
        val movement = offset(anchor.latitude, anchor.longitude, fix.latitude, fix.longitude)
        if (elapsed < 500 || movement.distance < maxOf(8.0, anchor.accuracyMeters, fix.accuracyMeters, elapsed * 0.0025)) {
            return inferredCourse
        }
        inferredCourse = movement.heading
        if (elapsed >= 4_000) headingAnchor = fix
        return inferredCourse
    }

    fun shouldAnnounce(approach: RadarApproach, elapsedMillis: Long): Boolean {
        val point = approach.point
        if (elapsedMillis - lastAnnouncement < 8_000 || announced.any {
                it.id == point.id ||
                    offset(it.latitude, it.longitude, point.latitude, point.longitude).distance <= 50.0
            }) return false
        announced += point
        lastAnnouncement = elapsedMillis
        return true
    }

    private data class Offset(val east: Double, val north: Double) {
        val distance get() = hypot(east, north)
        val heading get() = Math.toDegrees(atan2(east, north))
    }

    private companion object {
        const val MINIMUM_INTERVAL_MS = 900L
    }

    private fun offset(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Offset {
        val north = (toLat - fromLat) * 111_195.0
        val east = (toLon - fromLon) * 111_195.0 * cos(Math.toRadians((toLat + fromLat) / 2))
        return Offset(east, north)
    }
}
