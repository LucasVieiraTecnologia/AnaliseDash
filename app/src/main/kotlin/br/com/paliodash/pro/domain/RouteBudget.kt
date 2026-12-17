package br.com.paliodash.pro.domain

internal data class RouteBudget(
    val km: Double, val liters: Double, val fuel: Double, val expenses: Double,
    val balance: Double?, val perKm: Double?, val perHour: Double?
)

internal fun routeBudget(
    outbound: Double, back: Double, efficiency: Double, price: Double,
    reservePerKm: Double = 0.0, extra: Double = 0.0, payout: Double? = null, minutes: Double? = null
): RouteBudget? {
    if (listOfNotNull(outbound,back,efficiency,price,reservePerKm,extra,payout,minutes)
            .any { !it.isFinite() || it < 0 }) return null
    if (outbound <= 0 || efficiency <= 0 || price <= 0 || minutes == 0.0) return null
    val distance = outbound + back
    val liters = distance / efficiency
    val fuel = liters * price
    val total = fuel + reservePerKm * distance + extra
    val balance = payout?.minus(total)
    val perKm = balance?.div(distance)
    val perHour = if (balance != null && minutes != null) balance * 60 / minutes else null
    if (listOfNotNull(distance,liters,fuel,total,balance,perKm,perHour).any { !it.isFinite() }) return null
    return RouteBudget(distance, liters, fuel, total, balance, perKm, perHour)
}

private val DECIMAL_PATTERN = Regex("[0-9]+(\\.[0-9]+)?")

internal fun parseDecimal(value: String): Double? = value.trim().replace(',', '.')
    .takeIf(DECIMAL_PATTERN::matches)?.toDoubleOrNull()?.takeIf(Double::isFinite)

internal fun formatInputDecimal(value: Double): String {
    if (!value.isFinite()) return ""
    val rounded = kotlin.math.round(value * 100.0) / 100.0
    return if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString()
    else String.format(java.util.Locale.ROOT, "%.2f", rounded).trimEnd('0').trimEnd('.').replace('.', ',')
}
