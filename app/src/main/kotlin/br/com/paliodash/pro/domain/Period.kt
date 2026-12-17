package br.com.paliodash.pro.domain

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.ceil

data class PeriodPoint(val startedAt: Long, val km: Double, val liters: Double, val cost: Double)
internal data class PeriodTotals(val days: List<Double>, val count: Int, val liters: Double, val cost: Double, val incomplete: Boolean) {
    val km get() = days.sum()
}

internal fun dayLimits(now: Long, days: Int, zone: TimeZone = TimeZone.getDefault()): List<Long> {
    require(days in 1..31)
    val cal = Calendar.getInstance(zone).apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY,0)
        set(Calendar.MINUTE,0)
        set(Calendar.SECOND,0)
        set(Calendar.MILLISECOND,0)
        add(Calendar.DAY_OF_MONTH, 1-days)
    }
    return List(days+1) { cal.timeInMillis.also { cal.add(Calendar.DAY_OF_MONTH,1) } }
}

internal fun periodSummary(limits: List<Long>, rows: List<PeriodPoint>): PeriodTotals {
    val series = MutableList(limits.size-1) { 0.0 }
    var count = 0
    var liters = 0.0
    var cost = 0.0
    var incomplete = false
    rows.forEach { row ->
        val pos = limits.binarySearch(row.startedAt).let { if (it < 0) -it-2 else it }
        if (pos in series.indices && listOf(row.km,row.liters,row.cost).all { it.isFinite() && it >= 0 }) {
            series[pos] += row.km
            count++
            liters += row.liters
            cost += row.cost
            if (row.liters == 0.0 || row.cost == 0.0) incomplete = true
        }
    }
    return PeriodTotals(series, count, liters, cost, incomplete)
}

internal fun maintenanceNote(due: Double, odometer: Double): String? {
    val remaining = due - odometer
    return when {
        !remaining.isFinite() || remaining > 500 -> null
        remaining < 0 -> "Vencida há ${ceil(-remaining).toLong()} km"
        remaining == 0.0 -> "Revisão prevista agora"
        else -> "Faltam ${ceil(remaining).toLong()} km"
    }
}
