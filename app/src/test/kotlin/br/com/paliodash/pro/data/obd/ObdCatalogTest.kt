package br.com.paliodash.pro.data.obd

import br.com.paliodash.pro.domain.Signal
import org.junit.Assert.*
import org.junit.Test

class ObdCatalogTest {
    @Test fun combinesCapabilityMasksFromMultipleResponsesWithoutListingContinuationPids() {
        val data = ElmParser.parse("0100", "410080000001\r410008000000")
        val supported = ElmParser.supportedPids(data, 0)!!
        assertEquals(setOf(0x01, 0x05, 0x20), supported)
        assertEquals(setOf(0x01, 0x05), PidSupport(supported).advertised)
    }

    @Test fun readsCompleteSegmentedResponsesAndRejectsIncompleteOnes() {
        val full = ElmParser.parse("0170", "00A\r0: 41 70 01 02 03 04\r1: 05 06 07 08")
        val incomplete = ElmParser.parse("0170", "00A\r0: 41 70 01 02 03 04")
        assertEquals(listOf("0102030405060708"), ElmParser.mode01Frames(full, 0x70))
        assertTrue(ElmParser.mode01Frames(incomplete, 0x70).isEmpty())
    }

    @Test fun decodesRuntimeFromTwoBytes() {
        val reply = ElmParser.parse("011F", "411F0102")
        assertEquals(258.0, ElmParser.decode(Signal.RUNTIME, reply)!!, 0.0)
    }
}
