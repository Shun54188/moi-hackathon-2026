package tw.hackathon.wuai.assess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatusStabilizerTest {
    private val moto = ScanStatus(StatusKind.IN_PATH, "機車")
    private val none = ScanStatus.NONE

    @Test
    fun needsThreeSame_beforeFirstUpdate() {
        val s = StatusStabilizer()
        assertNull(s.offer(moto))
        assertNull(s.offer(moto))
        assertEquals(moto, s.offer(moto))
        assertEquals(moto, s.current)
    }

    @Test
    fun singleFlicker_doesNotChangeStable() {
        val s = StatusStabilizer()
        repeat(3) { s.offer(none) }
        assertNull(s.offer(moto))   // 視窗：none none none moto
        assertNull(s.offer(none))   // 視窗：none none moto none
        assertEquals(none, s.current)
    }

    @Test
    fun threeOfLastFour_switches() {
        val s = StatusStabilizer()
        repeat(4) { s.offer(none) }
        assertNull(s.offer(moto))   // none none none moto
        assertNull(s.offer(moto))   // none none moto moto
        assertEquals(moto, s.offer(moto)) // none moto moto moto
    }

    @Test
    fun alternatingResults_neverStabilize() {
        val s = StatusStabilizer()
        repeat(10) { i -> assertNull(s.offer(if (i % 2 == 0) moto else none)) }
        assertNull(s.current)
    }

    @Test
    fun sameStable_isNotReportedTwice() {
        val s = StatusStabilizer()
        repeat(3) { s.offer(moto) }
        assertNull(s.offer(moto))
        assertNull(s.offer(moto))
    }

    @Test
    fun differentLabel_countsAsDifferentStatus() {
        val s = StatusStabilizer()
        repeat(3) { s.offer(moto) }
        val chair = ScanStatus(StatusKind.IN_PATH, "椅子")
        s.offer(chair); s.offer(chair)
        assertEquals(chair, s.offer(chair))
    }
}
