package br.com.paliodash.pro.domain
import java.util.TimeZone
import org.junit.Assert.*
import org.junit.Test

class PeriodTest {
    @Test fun boundaries() {
        val range = dayLimits(0L,7,TimeZone.getTimeZone("GMT"))
        assertEquals(8,range.size)
        val points = listOf(range.first()-1,range.first(),0L,range.last()-1,range.last()).map { PeriodPoint(it,5.0,.5,3.0) }
        val result = periodSummary(range,points)
        assertEquals(3,result.count)
        assertEquals(15.0,result.km,.001)
        assertEquals(10.0,result.days.last(),.001)
        assertEquals(9.0,result.cost,.001)
        assertFalse(result.incomplete)
    }
    @Test fun thirtyDaysManyTrips() {
        val result = periodSummary(listOf(0L,100L),List(100) { PeriodPoint(it.toLong(),1.0,0.0,0.0) })
        assertEquals(100,result.count)
        assertTrue(result.incomplete)
    }
    @Test fun daylightSavingCalendar() {
        val range = dayLimits(1710100800000L,7,TimeZone.getTimeZone("America/New_York"))
        assertTrue(range.zipWithNext().any { (a,b) -> b-a == 23*3600000L })
    }
    @Test fun maintenance() {
        assertNull(maintenanceNote(10501.0,10000.0))
        assertEquals("Faltam 500 km",maintenanceNote(10500.0,10000.0))
        assertEquals("Revisão prevista agora",maintenanceNote(10000.0,10000.0))
        assertEquals("Vencida há 1 km",maintenanceNote(9999.0,10000.0))
    }
}
