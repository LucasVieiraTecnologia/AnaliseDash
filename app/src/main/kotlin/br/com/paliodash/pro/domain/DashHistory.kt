package br.com.paliodash.pro.domain

internal enum class Trace(val title: String, val unit: String, val span: Double) {
    COOLANT("Motor", "°C", 10.0), ROTATION("RPM", "rpm", 500.0),
    VOLTS("Tensão", "V", 1.0), SPEED("Velocidade", "km/h", 20.0);

    fun value(data: Instruments): Double? = when (this) {
        COOLANT -> data.temperature?.toDouble()
        ROTATION -> data.rpm?.toDouble()
        VOLTS -> data.voltage
        SPEED -> data.speed?.toDouble()
    }?.takeIf(Double::isFinite)
}

internal data class Frame(val time: Long, val data: Instruments)
internal data class Point(val time: Long, val value: Double, val linked: Boolean)
internal data class Plot(val points: List<Point>, val min: Double, val max: Double, val bottom: Double, val top: Double)

internal class DashHistory {
    private val frames = ArrayDeque<Frame>()
    fun add(frame: Frame): List<Frame> {
        val previous = frames.lastOrNull()?.time
        if (previous != null && frame.time < previous) frames.clear()
        if (frame.time == previous) frames.removeLast()
        while (frames.size >= 61 || (frames.isNotEmpty() && frame.time - frames.first().time > 60_000)) frames.removeFirst()
        frames.addLast(frame)
        return frames.toList()
    }
}

internal fun List<Frame>.plot(trace: Trace): Plot? {
    val points = mapIndexedNotNull { i, f ->
        val v = trace.value(f.data) ?: return@mapIndexedNotNull null
        val prev = getOrNull(i-1)
        val link = prev != null && f.time - prev.time in 1..1800 &&
            trace.value(prev.data) != null && (trace != Trace.SPEED || f.data.gps == prev.data.gps)
        Point(f.time, v, link)
    }
    if (points.isEmpty()) return null
    val low = points.minOf { it.value }
    val high = points.maxOf { it.value }
    val mid = (low + high) / 2
    val pad = maxOf(trace.span, high - low) * .6
    return Plot(points, low, high, mid - pad, mid + pad)
}

internal fun TripTotals.costPerKm(price: Double): Double? {
    if (comparableKm < .1 || comparableLiters <= 0 || price <= 0) return null
    return (price * comparableLiters / comparableKm).takeIf { it.isFinite() }
}

internal enum class Face(val label: String) {
    ARC("Arco"), DIGITAL("Digital"), ECO("Eco"), GT("GT");
    companion object {
        fun load(name: String?) = entries.firstOrNull { it.name == name } ?: ARC
    }
}
