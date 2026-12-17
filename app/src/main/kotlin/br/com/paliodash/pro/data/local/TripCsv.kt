package br.com.paliodash.pro.data.local

import java.io.Writer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.round

internal object TripCsv {
    fun write(writer: Writer, vehicleName: String, trips: List<TripRow>) {
        val date = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        writer.write("\uFEFF")
        writer.write("veiculo;inicio_utc;fim_ou_atualizacao_utc;distancia_km;combustivel_estimado_l;consumo_medio_km_l;custo_brl\r\n")
        for (trip in trips) {
            val fields = listOf(
                quote(vehicleName), date.format(Date(trip.startedAt)), date.format(Date(trip.updatedAt)),
                decimal(trip.km), decimal(trip.liters), decimal(trip.average), decimal(trip.cost),
            )
            writer.write(fields.joinToString(";"))
            writer.write("\r\n")
        }
    }

    private fun quote(text: String) = "\"${text.replace("\"", "\"\"")}\""

    private fun decimal(value: Double?): String =
        value?.takeIf { it.isFinite() }?.let { (round(it * 1_000) / 1_000).toString().replace('.', ',') }.orEmpty()
}
