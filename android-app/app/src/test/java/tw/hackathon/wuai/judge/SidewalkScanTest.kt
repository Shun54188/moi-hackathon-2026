package tw.hackathon.wuai.judge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 移植自 AI_race tests/live-scan.test.mjs 與 tests/scan.test.mjs。 */
class SidewalkScanTest {

    private val width = 200
    private val height = 80
    private val calibration = Calibration.make(
        listOf(Pt(0.0, 80.0), Pt(199.0, 80.0), Pt(199.0, 0.0), Pt(0.0, 0.0)),
        RectSpec(200.0, 80.0, 0.0),
        ImageSize(width, height),
    )!!
    private val params = ParamSettings(rectWidthCm = 200.0, rectLengthCm = 80.0, nearCm = 0.0)
        .resolve(Profile("manual", "手動輪椅", 70.0, 10.0), SourceKind.LIVE)

    private fun filled(v: Int) = Mask(width, height, ByteArray(width * height) { v.toByte() })

    private fun scene(label: String, left: Int, right: Int, groundLabel: String? = null): ScanInput {
        val ground = filled(1)
        val mask = filled(0)
        for (y in 30..42) for (x in left until right) {
            ground.data[y * width + x] = 0
            mask.data[y * width + x] = 1
        }
        return if (groundLabel == "road") {
            ScanInput(listOf(SegLabel("road", ground), SegLabel(label, mask)), null, false, null)
        } else {
            ScanInput(listOf(SegLabel(label, mask)), ground, false, null)
        }
    }

    @Test fun `同一輛機車位於側邊或中間會得到不同輪椅通行結果`() {
        assertEquals(JudgeStatus.CANDIDATE, assessLiveScan(scene("motorcycle", 0, 50), calibration, params).result.status)
        val middle = assessLiveScan(scene("motorcycle", 70, 130), calibration, params)
        assertEquals(JudgeStatus.BLOCKED, middle.result.status)
        assertEquals("motorcycle", middle.obstacle!!.category)
    }

    @Test fun `只有疑似標線、行人遮擋或未校正時不判為確定受阻`() {
        assertEquals(JudgeStatus.UNKNOWN, assessLiveScan(scene("person", 65, 135), calibration, params).result.status)
        val s = scene("car", 60, 140)
        assertEquals(JudgeStatus.UNKNOWN, assessLiveScan(ScanInput(s.labels, s.sidewalk, true, null), calibration, params).result.status)
        assertEquals(JudgeStatus.UNKNOWN, assessLiveScan(s, null, params).result.status)
    }

    @Test fun `連續三次受阻才詢問，持續受阻或偶爾看不清時不重複詢問`() {
        var state: LiveReport? = null
        val seq = listOf("B", "B", "U", "B", "B", "B", "U", "B", "B", "B", "C", "C", "B", "B", "B")
        val prompts = seq.mapIndexedNotNull { i, s ->
            val status = when (s) { "B" -> JudgeStatus.BLOCKED; "C" -> JudgeStatus.CANDIDATE; else -> JudgeStatus.UNKNOWN }
            state = LiveReport.update(state, status)
            if (state?.shouldPrompt == true) i else null
        }
        assertEquals(listOf(5, 14), prompts)
    }

    @Test fun `校正區內被標成 road 的地面也算地面`() {
        val middle = assessLiveScan(scene("motorcycle", 70, 130, "road"), calibration, params)
        assertEquals(JudgeStatus.BLOCKED, middle.result.status)
        assertEquals("motorcycle", middle.obstacle!!.category)
        assertEquals(JudgeStatus.CANDIDATE, assessLiveScan(scene("motorcycle", 0, 50, "road"), calibration, params).result.status)
    }

    @Test fun `完全沒有 sidewalk 也沒有 road 時仍是無法確認`() {
        val r = assessLiveScan(ScanInput(emptyList(), null, false, null), calibration, params)
        assertEquals(JudgeStatus.UNKNOWN, r.result.status)
        assertEquals(Reason.NO_GROUND_EVIDENCE, r.result.reason)
    }

    @Test fun `使用者圈的範圍可修正 AI 結果`() {
        val clear = ScanInput(emptyList(), filled(1), false, null)
        assertEquals(JudgeStatus.CANDIDATE, assessLiveScan(clear, calibration, params).result.status)
        val box = listOf(Pt(-35.0, 30.0), Pt(35.0, 30.0), Pt(35.0, 45.0), Pt(-35.0, 45.0))
        assertEquals(JudgeStatus.BLOCKED, assessLiveScan(clear, calibration, params, Overrides(blockedGround = listOf(box))).result.status)
        val blind = ScanInput(listOf(SegLabel("road", filled(0))), filled(0), false, null)
        assertNotEquals(JudgeStatus.CANDIDATE, assessLiveScan(blind, calibration, params).result.status)
        val whole = listOf(Pt(0.0, 0.0), Pt(width.toDouble(), 0.0), Pt(width.toDouble(), height.toDouble()), Pt(0.0, height.toDouble()))
        assertEquals(JudgeStatus.CANDIDATE, assessLiveScan(blind, calibration, params, Overrides(freeImage = listOf(whole))).result.status)
    }

    // ── scan.test.mjs：整理分割結果 ──
    private fun seg(label: String, points: List<Pair<Int, Int>>): SegLabel {
        val data = ByteArray(20 * 20)
        for ((x, y) in points) data[y * 20 + x] = 1
        return SegLabel(label, Mask(20, 20, data))
    }

    private fun box(left: Int, right: Int, top: Int, bottom: Int) =
        (top until bottom).flatMap { y -> (left until right).map { x -> x to y } }

    @Test fun `只有車道或零星像素時，不宣稱掃描到人行道`() {
        assertNull(summarizeScan(listOf(seg("road", box(0, 20, 10, 20)))).sidewalk)
        assertNull(summarizeScan(listOf(seg("sidewalk", listOf(12 to 16)))).sidewalk)
    }

    @Test fun `辨識前方人行道，車道上的車不算疑似占用`() {
        val sidewalk = seg("sidewalk", box(4, 12, 13, 20))
        val car = seg("car", box(13, 19, 8, 16))
        val r = summarizeScan(listOf(sidewalk, car))
        assertSame(sidewalk.mask, r.sidewalk)
        assertTrue(r.possibleObstacles.isEmpty())
    }

    @Test fun `物體貼地位置鄰接人行道時，標示疑似占用`() {
        val sidewalk = seg("sidewalk", box(4, 12, 13, 20))
        val bicycle = seg("bicycle", box(6, 10, 9, 13))
        assertEquals(listOf("自行車"), summarizeScan(listOf(sidewalk, bicycle)).possibleObstacles)
    }

    @Test fun `漏辨識時標出連到近端的藍綠鋪面，忽略孤立色塊`() {
        val road = seg("road", box(0, 20, 7, 20))
        val argb = IntArray(400)
        fun paint(points: List<Pair<Int, Int>>) = points.forEach { (x, y) -> argb[y * 20 + x] = 0xFF307A84.toInt() }
        paint(box(2, 6, 8, 13))
        assertNull(summarizeScan(listOf(road), Pixels(20, 20, argb)).sidewalk)
        paint(box(8, 14, 10, 20))
        val r = summarizeScan(listOf(road), Pixels(20, 20, argb))
        assertTrue(r.painted)
        assertTrue(r.sidewalk!![19 * 20 + 10])
        assertTrue(!r.sidewalk[10 * 20 + 3])
    }
}
