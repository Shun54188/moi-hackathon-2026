package tw.hackathon.wuai.judge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 移植自 AI_race tests/core.test.mjs（討論04 驗收案例），兩版應得到相同結果。 */
class PassabilityTest {

    private fun rect(x0: Double, x1: Double, y0: Double, y1: Double) =
        listOf(Pt(x0, y0), Pt(x1, y0), Pt(x1, y1), Pt(x0, y1))

    private val corridor = Corridor(-100.0, 100.0)
    private val range = Span(0.0, 200.0)

    private fun grid(
        blocked: List<Poly> = emptyList(),
        unknown: List<Poly> = emptyList(),
        margin: Double = 5.0,
    ) = buildGrid(null, corridor, range, 5.0, blockedGround = blocked, unknownGround = unknown, marginCm = margin)

    @Test fun `淨空走廊 → 有候選動線`() {
        val r = assess(grid(), 90.0)
        assertEquals(JudgeStatus.CANDIDATE, r.status)
        assertTrue(r.path!!.isNotEmpty())
    }

    @Test fun `紙箱靠一側、另一側全程夠寬 → 有候選動線`() {
        val r = assess(grid(listOf(rect(40.0, 100.0, 80.0, 120.0))), 90.0)
        assertEquals(JudgeStatus.CANDIDATE, r.status)
        assertTrue("動線要繞過紙箱", r.path!!.all { it.x < 40 })
    }

    @Test fun `紙箱放中間、左右各自不足 → 通行空間不足`() {
        val r = assess(grid(listOf(rect(-30.0, 30.0, 80.0, 120.0))), 90.0)
        assertEquals(JudgeStatus.BLOCKED, r.status)
        assertEquals(Reason.NARROW_CROSS_SECTION, r.reason)
        assertTrue(r.bottleneck!!.yCm in 80.0..120.0)
    }

    @Test fun `兩處空隙各自夠寬但接不起來 → 無法確認`() {
        val g = grid(listOf(rect(-100.0, 0.0, 60.0, 80.0), rect(0.0, 100.0, 100.0, 120.0)), margin = 0.0)
        assertEquals(JudgeStatus.UNKNOWN, assess(g, 90.0).status)
    }

    @Test fun `窄縫剛好在門檻附近 → 無法確認`() {
        val g = grid(listOf(rect(-100.0, -45.0, 80.0, 120.0), rect(45.0, 100.0, 80.0, 120.0)))
        assertEquals(JudgeStatus.UNKNOWN, assess(g, 90.0).status)
    }

    @Test fun `唯一可能的動線經過未知區 → 無法確認（遮擋）`() {
        val g = grid(listOf(rect(-100.0, -10.0, 80.0, 120.0)), listOf(rect(-10.0, 100.0, 80.0, 160.0)))
        val r = assess(g, 90.0)
        assertEquals(JudgeStatus.UNKNOWN, r.status)
        assertEquals(Reason.OCCLUDED, r.reason)
    }

    @Test fun `沒有校正 → 無法確認`() {
        val r = assess(null, 90.0)
        assertEquals(JudgeStatus.UNKNOWN, r.status)
        assertEquals(Reason.OUTSIDE_CALIBRATION, r.reason)
    }

    @Test fun `橫跨通道的薄障礙落在採樣列之間也不會產生候選動線`() {
        assertNotEquals(JudgeStatus.CANDIDATE, assess(grid(listOf(rect(-100.0, 100.0, 49.0, 51.0))), 90.0).status)
    }

    @Test fun `四點交叉或尺寸無效時拒絕校正`() {
        val size = ImageSize(1280, 720)
        val m = RectSpec(120.0, 200.0, 50.0)
        assertNull(Calibration.make(listOf(Pt(300.0, 680.0), Pt(980.0, 680.0), Pt(480.0, 300.0), Pt(800.0, 300.0)), m, size))
        assertNull(Calibration.make(listOf(Pt(100.0, 600.0), Pt(1100.0, 600.0), Pt(100.0, 200.0), Pt(1100.0, 200.0)), m, size))
        assertNull(Calibration.make(listOf(Pt(300.0, 680.0), Pt(980.0, 680.0), Pt(800.0, 300.0), Pt(480.0, 300.0)), m.copy(lengthCm = 0.0), size))
    }

    private val img = listOf(Pt(300.0, 900.0), Pt(980.0, 900.0), Pt(800.0, 500.0), Pt(480.0, 500.0))
    private fun calib() = Calibration.make(img, RectSpec(120.0, 200.0, 50.0), ImageSize(1280, 960))

    @Test fun `四點校正可來回換算`() {
        val c = calib()
        assertNotNull(c)
        val g = c!!.imageToGround(Pt(300.0, 900.0))!!
        assertTrue(abs(g.x + 60) < 1e-6 && abs(g.y - 50) < 1e-6)
        val back = c.groundToImage(Pt(0.0, 150.0))!!
        val again = c.imageToGround(back)!!
        assertTrue(abs(again.x) < 1e-6 && abs(again.y - 150) < 1e-6)
        assertNull("地平線以上（天空）拿不到地面座標", c.imageToGround(Pt(640.0, 10.0)))
    }

    @Test fun `校正後：鏡頭看不到的地方是未知`() {
        val c = calib()!!
        val corr = Corridor(-60.0, 60.0)
        val rng = Span(50.0, 250.0)
        val unmarked = buildGrid(c, corr, rng, 5.0)
        assertEquals("入鏡不代表是可通行地面", JudgeStatus.UNKNOWN, assess(unmarked, 90.0).status)
        assertEquals("缺乏證據時也不能判定通道太窄", JudgeStatus.UNKNOWN, assess(unmarked, 130.0).status)
        val g = buildGrid(c, corr, rng, 5.0, freeImage = listOf(img))
        assertEquals(JudgeStatus.CANDIDATE, assess(g, 90.0).status)
    }
}
