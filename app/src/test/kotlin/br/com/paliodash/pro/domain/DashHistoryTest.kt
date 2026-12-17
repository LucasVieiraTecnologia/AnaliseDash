package br.com.paliodash.pro.domain

import org.junit.Assert.*
import org.junit.Test

class DashHistoryTest {
    private fun frame(t: Long, temp: Int? = 80, gps: Boolean = false) =
        Frame(t, Instruments(35,gps,1800,temp,13.8))

    @Test fun oneMinuteOnly() {
        val h = DashHistory()
        repeat(300) { h.add(frame(it*1000L)) }
        val series = h.add(frame(300000))
        assertEquals(61,series.size)
        assertEquals(240000L,series.first().time)
    }

    @Test fun fixedBoundAtHighFrequency() {
        val h = DashHistory()
        repeat(1000) { h.add(frame(it.toLong())) }
        assertEquals(61,h.add(frame(1000)).size)
    }

    @Test fun clockResetAndDuplicate() {
        val h = DashHistory()
        h.add(frame(200))
        assertEquals(85,h.add(frame(200,85)).single().data.temperature)
        assertEquals(10L,h.add(frame(10)).single().time)
    }

    @Test fun missingSampleDoesNotInventLine() {
        val series = listOf(frame(0),frame(500,null),frame(1000,85),frame(2000,86))
        val plot = series.plot(Trace.COOLANT)!!
        assertEquals(listOf(false,false,true),plot.points.map { it.linked })
        assertEquals(80.0,plot.min,0.0)
        assertEquals(86.0,plot.max,0.0)
    }

    @Test fun switchGpsBreaksOnlySpeedLine() {
        val series = listOf(frame(0),frame(1000,gps=true))
        assertFalse(series.plot(Trace.SPEED)!!.points.last().linked)
        assertTrue(series.plot(Trace.ROTATION)!!.points.last().linked)
    }

    @Test fun backgroundPauseAndExpiredWindow() {
        val h = DashHistory()
        h.add(frame(1))
        assertFalse(h.add(frame(5000)).plot(Trace.VOLTS)!!.points.last().linked)
        assertNull(h.add(frame(70000,null)).plot(Trace.COOLANT))
    }

    @Test fun flatChartHasRange() {
        val plot = listOf(frame(0),frame(1000)).plot(Trace.COOLANT)!!
        assertTrue(plot.top > plot.max && plot.bottom < plot.min)
    }

    @Test fun chargeOnlyMatchedReadings() {
        val trip = TripTotals(100.0,15.0,10.0,1.0,99.0)
        assertEquals(.60,trip.costPerKm(6.0)!!,.00001)
        assertNull(trip.costPerKm(0.0))
        assertNull(trip.costPerKm(Double.NaN))
        assertNull(trip.copy(comparableKm=.09).costPerKm(6.0))
        assertNull(trip.copy(comparableLiters=0.0).costPerKm(6.0))
    }

    @Test fun preferenceRestored() {
        assertEquals(Face.ARC,Face.load("old"))
        assertEquals(Face.ECO,Face.load("ECO"))
        assertEquals(Face.DIGITAL,Face.load("DIGITAL"))
        assertEquals(Face.GT,Face.load("GT"))
    }
}
