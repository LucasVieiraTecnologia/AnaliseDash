package br.com.paliodash.pro.domain

import org.junit.Assert.*
import org.junit.Test

class SessionTest {
    private val eco = EcoSnapshot.from(TripSample(60.0,5.0),TripTotals(40.0,3.1,30.0,3.0),6.0)!!
    private val health = VehicleHealth(speed=HealthReading(60.0,0,"ECU"),eco=eco)
    @Test fun measurements() {
        assertEquals(12.0,eco.instant!!,0.001)
        assertEquals(.6,eco.perKm!!,.001)
        assertEquals(10.0,eco.average!!,.001)
        assertTrue(eco.valid())
        assertFalse(eco.copy(coveredKm=41.0).valid())
        assertFalse(eco.copy(price=Double.POSITIVE_INFINITY).valid())
    }
    @Test fun noPriceOrSpeed() {
        val row = EcoSnapshot.from(TripSample(0.0,.75),TripTotals(),0.0)!!
        assertNull(row.instant)
        assertNull(row.price)
        assertNull(row.perKm)
        assertEquals(.75,row.hourly!!,.0001)
    }
    @Test fun liveMirror() {
        val result = health.forMirror(Stage.LIVE,2500)
        assertEquals(LinkStep.WIFI,result.mirrorStep())
        assertEquals(eco,result.eco)
    }
    @Test fun staleOrFutureDataRemoved() {
        for (age in listOf(-1L,2501L)) {
            val result = health.forMirror(Stage.LIVE,age)
            assertEquals(LinkStep.STALE,result.mirrorStep())
            assertNull(result.eco)
            assertNull(result.speed)
        }
    }
    @Test fun inactiveStageClearsTrip() {
        Stage.entries.filterNot { it == Stage.LIVE }.forEach {
            val result = health.forMirror(it,0)
            assertNull(result.speed)
            assertNull(result.eco)
            assertEquals(LinkStep.WIFI_NO_OBD,result.mirrorStep())
        }
        assertNull(health.copy(simulation=true).forMirror(Stage.LIVE,0).eco)
    }
    @Test fun statusPriority() {
        assertEquals(LinkStep.KEY,linkStep(Stage.IDLE,false,LinkStep.KEY))
        assertEquals(LinkStep.SCAN,linkStep(Stage.ERROR,true,null))
        assertEquals(LinkStep.RETRY,linkStep(Stage.RETRY,false,null))
    }
    @Test fun historyBoundedAndDistinct() {
        var log = emptyList<LinkEvent>()
        repeat(40) { log = log.record(if (it%2 == 0) LinkStep.PAIR else LinkStep.ECU,it.toLong()) }
        assertEquals(12,log.size)
        assertEquals(39L,log.first().at)
        assertSame(log,log.record(LinkStep.ECU,100L))
    }
    @Test fun groupedKey() {
        val key = "0123abcd".repeat(4)
        assertEquals(key,normalizedKey(key.chunked(4).joinToString(" - ")))
        assertNull(normalizedKey(key.drop(1)))
        assertNull(normalizedKey("z".repeat(32)))
    }
    @Test fun fourDigitPinAndHexKeyDerivation() {
        assertEquals("4821", normalizedPin(" 48 21 "))
        assertNull(normalizedPin("482"))
        assertNull(normalizedPin("48219"))
        assertNull(normalizedPin("48a1"))
        val pinKey = mirrorKeyFromCode("4821")
        assertNotNull(pinKey)
        assertEquals(16, pinKey!!.size)
        assertArrayEquals(pinKey, mirrorKeyFromCode("48 21"))
        val hex = "0123abcd".repeat(4)
        val hexKey = mirrorKeyFromCode(hex)
        assertNotNull(hexKey)
        assertEquals(16, hexKey!!.size)
        assertNull(mirrorKeyFromCode("invalid"))
    }
    @Test fun simulationMirrorRequiresExplicitOptIn() {
        val sim = health.copy(simulation = true)
        assertEquals(LinkStep.WIFI_NO_OBD, sim.forMirror(Stage.SIMULATION, 0).mirrorStep())
        assertEquals(LinkStep.WIFI, sim.forMirror(Stage.SIMULATION, 0, allowSimulation = true).mirrorStep())
        assertEquals(LinkStep.STALE, sim.forMirror(Stage.SIMULATION, 2501, allowSimulation = true).mirrorStep())
    }
}
