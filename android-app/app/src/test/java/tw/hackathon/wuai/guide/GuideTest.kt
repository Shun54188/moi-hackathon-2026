package tw.hackathon.wuai.guide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.hackathon.wuai.judge.Mask
import tw.hackathon.wuai.judge.Region

class GuideTest {

    private fun obj(label: String, l: Double, t: Double, r: Double, b: Double, moving: Boolean = false) =
        GuideObject(label, moving, l, t, r, b)

    @Test fun `方位：正中、左側、右側`() {
        assertEquals(Direction.FRONT, GuideAssessor.classify(obj("椅子", 0.4, 0.6, 0.6, 0.9))!!.direction)
        assertEquals(Direction.LEFT, GuideAssessor.classify(obj("機車", 0.1, 0.6, 0.2, 0.9))!!.direction)
        assertEquals(Direction.RIGHT, GuideAssessor.classify(obj("機車", 0.8, 0.6, 0.9, 0.9))!!.direction)
    }

    @Test fun `遠近依底邊高度；太遠或兩側遠處不報`() {
        assertEquals(Band.NEAR, GuideAssessor.classify(obj("椅子", 0.4, 0.6, 0.6, 0.9))!!.band)
        assertEquals(Band.MID, GuideAssessor.classify(obj("椅子", 0.4, 0.5, 0.6, 0.7))!!.band)
        assertEquals(Band.FAR, GuideAssessor.classify(obj("椅子", 0.45, 0.3, 0.55, 0.5))!!.band)
        assertNull("底邊在地平線以上", GuideAssessor.classify(obj("椅子", 0.45, 0.1, 0.55, 0.3)))
        assertNull("兩側遠處", GuideAssessor.classify(obj("機車", 0.1, 0.3, 0.2, 0.5)))
    }

    @Test fun `句子不報公尺、不說安全`() {
        val near = GuideCue(Direction.FRONT, Band.NEAR, "椅子", false)
        assertEquals("前方有椅子，很近", near.message)
        assertEquals("右前方有機車", GuideCue(Direction.RIGHT, Band.MID, "機車", false).message)
        assertEquals("前方較遠處有機車", GuideCue(Direction.FRONT, Band.FAR, "機車", false).message)
        assertTrue(listOf(near.message).none { it.contains("安全") || it.contains("公尺") })
    }

    @Test fun `優先順序：前方很近的障礙最先`() {
        val cues = GuideAssessor.cues(
            listOf(
                obj("行人", 0.1, 0.5, 0.2, 0.8, moving = true),
                obj("機車", 0.45, 0.4, 0.55, 0.6),
                obj("椅子", 0.4, 0.6, 0.6, 0.95),
            ),
            null,
        )
        assertEquals("椅子", cues.first().label)
        assertEquals(Vibe.LONG2, cues.first().vibe)
    }

    @Test fun `認不出但擋住：只有前方沒有其他障礙時才報`() {
        val onlyUnknown = GuideAssessor.cues(emptyList(), Band.MID)
        assertEquals("前方有東西擋住", onlyUnknown.single().message)
        val withChair = GuideAssessor.cues(listOf(obj("椅子", 0.4, 0.6, 0.6, 0.9)), Band.MID)
        assertTrue(withChair.none { it.unknown })
    }

    @Test fun `前方很近看到就唸、之後每 4 秒提醒`() {
        val s = GuideSpeaker()
        val chair = GuideCue(Direction.FRONT, Band.NEAR, "椅子", false)
        val first = s.offer(chair, 0)
        assertEquals("前方有椅子，很近", first!!.text)
        assertEquals(Vibe.LONG2, first.vibe)
        assertTrue(first.urgent)
        assertNull(s.offer(chair, 250))
        assertNull(s.offer(chair, 1000))
        assertNotNull("4 秒後提醒", s.offer(chair, 4100))
        // 消失：不出聲
        assertNull(s.offer(null, 5000)); assertNull(s.offer(null, 5250))
        assertEquals("未偵測到已知障礙物", s.current())
    }

    @Test fun `普通提醒連續 2 次才唸`() {
        val s = GuideSpeaker()
        val moto = GuideCue(Direction.LEFT, Band.MID, "機車", false)
        assertNull(s.offer(moto, 0))
        assertEquals("左前方有機車", s.offer(moto, 300)!!.text)
    }

    @Test fun `同一個東西只是變遠，不重唸`() {
        val s = GuideSpeaker()
        val near = GuideCue(Direction.FRONT, Band.NEAR, "椅子", false)
        assertNotNull(s.offer(near, 0))
        val mid = near.copy(band = Band.MID)
        assertNull(s.offer(mid, 300)); assertNull(s.offer(mid, 600))
        assertEquals(Band.MID, s.stable!!.band)
        // 又變近：要唸
        assertNotNull(s.offer(near, 900))
    }

    @Test fun `轉彎後：新東西 1 次就唸，和剛才同一句也重唸`() {
        val s = GuideSpeaker()
        val moto = GuideCue(Direction.LEFT, Band.MID, "機車", false)
        s.offer(moto, 0); assertNotNull(s.offer(moto, 300))
        s.sceneChanged(1000)
        assertNotNull(s.offer(moto, 1100))
        // 快速期過了：恢復 2 次
        s.sceneChanged(5000, fastMs = 0)
        assertNull(s.offer(moto, 5100))
    }

    @Test fun `太近：框很大或貼底邊 → 前方很近`() {
        val huge = obj("障礙物", 0.1, 0.2, 0.9, 0.9)
        assertEquals(GuideCue(Direction.FRONT, Band.NEAR, "障礙物", false), GuideAssessor.cues(listOf(huge), null).single())
        val touching = obj("椅子", 0.62, 0.7, 0.75, 1.0)
        val far = GuideAssessor.cues(listOf(touching), null, footprint = { GuideAssessor.Footprint(10.0, 40.0, 200.0) })
        assertEquals(Band.NEAR, far.single().band)
    }

    @Test fun `偶爾一幀誤判不會唸`() {
        val s = GuideSpeaker()
        val chair = GuideCue(Direction.FRONT, Band.MID, "椅子", false)
        assertNull(s.offer(null, 0)); assertNull(s.offer(chair, 250)); assertNull(s.offer(null, 500)); assertNull(s.offer(null, 750))
        assertNull(s.stable)
    }

    // ── 有校正時用地面公分 ──
    @Test fun `地面座標：遠近依公尺、方位依是否碰到行進路線`() {
        val fp = GuideAssessor.Footprint(-20.0, 30.0, 100.0)
        assertEquals(GuideCue(Direction.FRONT, Band.NEAR, "機車", false), GuideAssessor.classifyGround("機車", false, fp))
        assertEquals(Band.MID, GuideAssessor.classifyGround("機車", false, fp.copy(y = 200.0))!!.band)
        assertEquals(Band.FAR, GuideAssessor.classifyGround("機車", false, fp.copy(y = 450.0))!!.band)
        assertNull("6 公尺外不報", GuideAssessor.classifyGround("機車", false, fp.copy(y = 650.0)))
        assertEquals(Direction.RIGHT, GuideAssessor.classifyGround("機車", false, GuideAssessor.Footprint(60.0, 120.0, 200.0))!!.direction)
        assertEquals(Direction.LEFT, GuideAssessor.classifyGround("機車", false, GuideAssessor.Footprint(-120.0, -60.0, 200.0))!!.direction)
        assertNull("離路線很遠的側邊物體不報", GuideAssessor.classifyGround("機車", false, GuideAssessor.Footprint(250.0, 300.0, 200.0)))
    }

    @Test fun `有地面座標就用地面判斷，換不出來才用畫面比例`() {
        val o = obj("椅子", 0.1, 0.6, 0.2, 0.9) // 畫面左側
        val cues = GuideAssessor.cues(listOf(o), null, footprint = { GuideAssessor.Footprint(-10.0, 20.0, 120.0) })
        assertEquals(Direction.FRONT, cues.single().direction)
        val fallback = GuideAssessor.cues(listOf(o), null, footprint = { null })
        assertEquals(Direction.LEFT, fallback.single().direction)
    }

    // ── 認不出但擋住 ──
    private fun groundMask(blockFromRow: Int?): Mask {
        val w = 40; val h = 40
        val data = ByteArray(w * h) { 1 }
        if (blockFromRow != null) for (r in 0..blockFromRow) for (c in 0 until w) data[r * w + c] = 0
        return Mask(w, h, data)
    }

    private val region = Region(0, 400, 1000, 600, null) // 影像 1000×1000，下半部

    @Test fun `前方地面在中段被擋斷 → 報擋住`() {
        // 遮罩 40 列對應影像 y 0.40～1.00；第 0～20 列沒有地面 → 約 y 0.72 以上被擋
        val band = UnknownObstacle.detect(groundMask(20), region, 1000, 1000)
        assertEquals(Band.MID, band)
    }

    @Test fun `整片都是地面 → 不報；近處看不到地面 → 無法判斷不報`() {
        assertNull(UnknownObstacle.detect(groundMask(null), region, 1000, 1000))
        assertNull(UnknownObstacle.detect(groundMask(39), region, 1000, 1000))
    }

    @Test fun `擋住的地方已經有偵測框 → 不重複報`() {
        val chair = GuideObject("椅子", false, 0.35, 0.5, 0.65, 0.73)
        assertNull(UnknownObstacle.detect(groundMask(20), region, 1000, 1000, listOf(chair)))
    }

    @Test fun `腳前地面比例`() {
        assertEquals(1.0, UnknownObstacle.nearGroundFraction(groundMask(null), region, 1000, 1000)!!, 1e-9)
        assertEquals(0.0, UnknownObstacle.nearGroundFraction(groundMask(39), region, 1000, 1000)!!, 1e-9)
    }

    // ── 樓梯 ──
    private fun stairsLabels(fromRow: Int): List<tw.hackathon.wuai.judge.SegLabel> {
        val w = 40; val h = 40
        val data = ByteArray(w * h)
        for (r in fromRow until h) for (c in 0 until w) data[r * w + c] = 1
        return listOf(tw.hackathon.wuai.judge.SegLabel("stairs", Mask(w, h, data)))
    }

    @Test fun `行進範圍有樓梯 → 報樓梯，不另報東西擋住`() {
        // 遮罩 40 列對應影像 y 0.40～1.00；第 30 列以下是樓梯 → y 0.85 以上 → 很近
        assertEquals(Band.NEAR, UnknownObstacle.stairs(stairsLabels(30), region, 1000, 1000))
        assertNull(UnknownObstacle.stairs(emptyList(), region, 1000, 1000))
        val cues = GuideAssessor.cues(emptyList(), Band.MID, stairs = Band.NEAR)
        assertEquals("前方有樓梯或台階，很近", cues.single().message)
    }
}
