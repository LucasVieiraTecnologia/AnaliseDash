package br.com.paliodash.pro.domain

enum class Fuel(val label: String, val afr: Double, val density: Double) {
    GASOLINE("Gasolina", 14.7, 0.745),
    ETHANOL("Etanol", 9.0, 0.789),
    BLEND("Mistura", 0.0, 0.0);

    companion object {
        fun fromName(name: String?): Fuel = entries.firstOrNull { it.name == name } ?: GASOLINE
    }
}

data class FuelSetup(
    val fuel: Fuel = Fuel.GASOLINE,
    val ethanolPercent: Double = 30.0,
    val efficiency: Double = 0.80,
    val price: Double = 0.0,
    val displacementCc: Int = 999,
)

data class TripSample(val speed: Double?, val litersPerHour: Double?) {
    val kmPerLiter: Double?
        get() = litersPerHour?.takeIf { it > 0 }?.let { rate -> speed?.takeIf { it > 0 }?.div(rate) }
}

fun Telemetry.tripSample(now: Long, setup: FuelSetup): TripSample {
    fun read(signal: Signal) = freshValue(signal, now)
    val speed = read(Signal.SPEED)
    val rpm = read(Signal.RPM)
    if (rpm == 0.0) return TripSample(speed, 0.0)
    val directRate = read(Signal.FUEL_RATE)
    if (rpm != null && directRate != null && directRate >= 0.0) {
        return TripSample(speed, directRate)
    }
    val ethanol = when (setup.fuel) {
        Fuel.GASOLINE -> 0.0
        Fuel.ETHANOL -> 1.0
        Fuel.BLEND -> (setup.ethanolPercent / 100.0).coerceIn(0.0, 1.0)
    }
    val airKgPerLiterFuel = (1 - ethanol) * Fuel.GASOLINE.afr * Fuel.GASOLINE.density +
        ethanol * Fuel.ETHANOL.afr * Fuel.ETHANOL.density
    val maf = read(Signal.MAF)
    if (rpm != null && maf != null && maf > 0.0 && airKgPerLiterFuel > 0.0) {
        return TripSample(speed, (maf / 1_000.0) * 3600.0 / airKgPerLiterFuel)
    }
    val map = read(Signal.MAP)
    val kelvin = read(Signal.IAT)?.plus(273.15)
    if (rpm == null || map == null || kelvin == null || map <= 0 || kelvin <= 0) return TripSample(speed, null)
    val airKgPerSecond = map * 1000 / (287.05 * kelvin) * (setup.displacementCc / 1_000_000.0) * rpm / 120 * setup.efficiency
    return TripSample(speed, airKgPerSecond * 3600 / airKgPerLiterFuel)
}

data class TripTotals(
    val km: Double = 0.0,
    val liters: Double = 0.0,
    val comparableKm: Double = 0.0,
    val comparableLiters: Double = 0.0,
    val cost: Double = 0.0,
) {
    val average: Double? get() = comparableLiters.takeIf { it > 0 }?.let { comparableKm / it }

    fun integrate(previous: TripSample, next: TripSample, elapsedMs: Long, price: Double): TripTotals {
        if (elapsedMs !in 1..2_500) return this
        val hours = elapsedMs / 3_600_000.0
        fun area(a: Double?, b: Double?) = if (a == null || b == null) null else (a + b) * hours / 2
        val distance = area(previous.speed, next.speed)
        val fuel = area(previous.litersPerHour, next.litersPerHour)
        val comparable = distance != null && fuel != null
        return TripTotals(km + (distance ?: 0.0), liters + (fuel ?: 0.0),
            comparableKm + (if (comparable) distance else 0.0),
            comparableLiters + (if (comparable) fuel else 0.0),
            cost + (fuel ?: 0.0) * price)
    }
}

enum class Heat { NORMAL, HIGH, CRITICAL }

class AlertRules {
    var heat = Heat.NORMAL
        private set
    private var voltage = ""
    val chargingAlert: String?
        get() = when (voltage) {
            "alta" -> "Tensão elevada no sistema elétrico"
            "baixa" -> "Tensão baixa com o motor ligado"
            else -> null
        }
    private var lastCodes: Set<String>? = null

    fun update(ect: Double?, rpm: Double?, volts: Double?, codes: Set<String>?): List<String> = buildList {
        if (ect != null) {
            val next = when {
                ect >= 105 || heat == Heat.CRITICAL && ect >= 103 -> Heat.CRITICAL
                ect >= 100 || heat != Heat.NORMAL && ect >= 98 -> Heat.HIGH
                else -> Heat.NORMAL
            }
            if (next > heat) add(if (next == Heat.CRITICAL) "Atenção. Temperatura crítica do motor." else "Atenção. Temperatura alta do motor.")
            heat = next
        } else heat = Heat.NORMAL
        if (volts != null) {
            val running = rpm != null && rpm >= 400
            val next = when {
                volts > 14.8 || voltage == "alta" && volts > 14.6 -> "alta"
                running && (volts < 12.2 || voltage == "baixa" && volts < 12.4) -> "baixa"
                else -> ""
            }
            if (next.isNotEmpty() && next != voltage) add(if (next == "alta") "Atenção. Sobretensão no sistema elétrico." else "Atenção. Tensão baixa com o motor ligado.")
            voltage = next
        } else voltage = ""
        if (codes != null) {
            val old = lastCodes
            if (old != null) (codes - old).sorted().forEach { add("Novo código de falha. ${it.toList().joinToString(" ")}.") }
            lastCodes = codes
        }
    }
}
