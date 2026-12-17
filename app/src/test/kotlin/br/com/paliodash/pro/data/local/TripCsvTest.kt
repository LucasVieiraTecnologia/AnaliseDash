package br.com.paliodash.pro.data.local

import java.io.StringWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TripCsvTest {
    @Test fun exportsUtf8HeaderUtcDatesAndDecimalComma() {
        val out = StringWriter()
        TripCsv.write(out, "Fiat \"Palio\"; 2010", listOf(
            TripRow("id", 0, 1500, 12.3458, 1.5, null, 7.25),
        ))
        val csv = out.toString()
        assertTrue(csv.startsWith("\uFEFFveiculo;inicio_utc;"))
        assertEquals("\"Fiat \"\"Palio\"\"; 2010\";1970-01-01T00:00:00Z;1970-01-01T00:00:01Z;12,346;1,5;;7,25",
            csv.split("\r\n")[1])
    }
}
