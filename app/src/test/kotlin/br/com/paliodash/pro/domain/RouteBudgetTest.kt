package br.com.paliodash.pro.domain

import org.junit.Assert.*
import org.junit.Test

class RouteBudgetTest {
    @Test fun roundTrip() {
        val result = routeBudget(40.0,20.0,12.0,6.0,.2,8.0,110.0,120.0)!!
        assertEquals(60.0,result.km,.00001)
        assertEquals(5.0,result.liters,.00001)
        assertEquals(50.0,result.expenses,.00001)
        assertEquals(60.0,result.balance!!,.00001)
        assertEquals(1.0,result.perKm!!,.00001)
        assertEquals(30.0,result.perHour!!,.00001)
    }
    @Test fun lossIsShown() {
        val loss = routeBudget(10.0,0.0,10.0,6.0,payout=2.0)!!
        assertEquals(-4.0,loss.balance!!,.001)
        assertNull(loss.perHour)
    }
    @Test fun onlyFuel() {
        val value = routeBudget(80.0,0.0,10.0,5.0)!!
        assertEquals(40.0,value.expenses,.00001)
        assertNull(value.balance)
    }
    @Test fun invalidData() {
        assertNull(routeBudget(10.0,0.0,0.0,5.0))
        assertNull(routeBudget(10.0,0.0,10.0,5.0,minutes=0.0))
        assertNull(routeBudget(10.0,-1.0,10.0,5.0))
        assertNull(routeBudget(10.0,0.0,Double.NaN,5.0))
        assertNull(routeBudget(10.0,0.0,10.0,5.0,extra=Double.POSITIVE_INFINITY))
    }
    @Test fun decimalWithComma() {
        assertEquals(5.89,parseDecimal(" 5,89 ")!!,.001)
        assertNull(parseDecimal("1.000,10"))
        assertNull(parseDecimal("NaN"))
    }
    @Test fun formatsCleanDecimalsAndRoundTrips() {
        assertEquals("80", formatInputDecimal(0.80 * 100))
        assertEquals("58", formatInputDecimal(0.58 * 100))
        assertEquals("0", formatInputDecimal(0.0))
        assertEquals("5,89", formatInputDecimal(5.89))
        assertEquals("6,1", formatInputDecimal(6.10))
        assertEquals("", formatInputDecimal(Double.NaN))
        assertEquals(5.89, parseDecimal(formatInputDecimal(5.89))!!, 0.0001)
    }
}
