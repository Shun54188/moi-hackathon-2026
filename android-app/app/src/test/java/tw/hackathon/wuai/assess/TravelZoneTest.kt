package tw.hackathon.wuai.assess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TravelZoneTest {
    private val zone = TravelZone.DEFAULT
    private val eps = 1e-4f

    @Test
    fun halfWidth_matchesSpecAtTopAndBottom() {
        assertEquals(0.16f, zone.halfWidthAt(0.45f), eps)   // 上寬 32%
        assertEquals(0.38f, zone.halfWidthAt(1.0f), eps)    // 下寬 76%
        assertEquals(0.27f, zone.halfWidthAt(0.725f), eps)  // 中間高度取平均
    }

    @Test
    fun centeredBoxOnGround_touches() {
        assertTrue(zone.bottomEdgeTouches(NormBox(0.40f, 0.50f, 0.60f, 0.80f)))
    }

    @Test
    fun boxAboveZoneTop_doesNotTouch() {
        // 底邊在 40% 高度，比梯形上緣（45%）還遠
        assertFalse(zone.bottomEdgeTouches(NormBox(0.40f, 0.20f, 0.60f, 0.40f)))
    }

    @Test
    fun boxBesideZone_doesNotTouch() {
        // 底邊在 60% 高度，梯形該處 x 範圍約 0.28–0.72
        assertFalse(zone.bottomEdgeTouches(NormBox(0.80f, 0.40f, 0.95f, 0.60f)))
        assertFalse(zone.bottomEdgeTouches(NormBox(0.02f, 0.40f, 0.20f, 0.60f)))
    }

    @Test
    fun boxOverlappingZoneEdge_touches() {
        // 只有一小角伸進梯形也算碰到
        assertTrue(zone.bottomEdgeTouches(NormBox(0.70f, 0.40f, 0.95f, 0.60f)))
    }

    @Test
    fun sameXRange_touchesOnlyWhenCloser() {
        // 同樣在右側 0.80–0.95：遠處不碰，近處梯形變寬後就碰到
        assertFalse(zone.bottomEdgeTouches(NormBox(0.80f, 0.40f, 0.95f, 0.60f)))
        assertTrue(zone.bottomEdgeTouches(NormBox(0.80f, 0.70f, 0.95f, 0.98f)))
    }

    @Test
    fun boxCutOffAtScreenBottom_usesBottomEdge() {
        assertTrue(zone.bottomEdgeTouches(NormBox(0.45f, 0.70f, 0.55f, 1.30f)))
    }
}
