package br.com.paliodash.pro.data.radar

import android.content.Context
import br.com.paliodash.pro.domain.RadarPoint
import br.com.paliodash.pro.domain.RadarType
import org.json.JSONObject

internal data class RadarCatalog(val published: String, val points: List<RadarPoint>) {
    companion object {
        const val SOURCE_URL = "https://dados.pbh.gov.br/dataset/fiscalizacao-eletronica/resource/e07751db-4ed5-4bb6-9a32-d488e15c4bbf"

        fun load(context: Context): RadarCatalog {
            val root = context.assets.open("radar/bh.json").bufferedReader().use { JSONObject(it.readText()) }
            val rows = root.getJSONArray("points")
            val points = List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                val type = RadarType.valueOf(row.getString("type"))
                RadarPoint(
                    id = row.getString("id"),
                    latitude = row.getDouble("lat"),
                    longitude = row.getDouble("lon"),
                    type = type,
                    address = row.getString("address"),
                    direction = if (row.isNull("direction")) null else row.getString("direction"),
                    limitKmh = row.optInt("limit").takeIf { type == RadarType.SPEED && it in 20..90 },
                )
            }
            require(points.isNotEmpty() && points.size == root.getInt("count") &&
                points.map(RadarPoint::id).toSet().size == points.size &&
                points.all { it.latitude in -20.08..-19.74 && it.longitude in -44.08..-43.81 })
            return RadarCatalog(root.getString("published"), points)
        }
    }
}
