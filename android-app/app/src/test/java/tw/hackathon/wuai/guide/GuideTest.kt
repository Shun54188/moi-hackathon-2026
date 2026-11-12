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

    @Test fun `穩定後才唸、改變才再唸、前方很近每 4 秒提醒`() {
        val s = GuideSpeaker()
        val chair = GuideCue(Direction.FRONT, Band.NEAR, "椅子", false)
        assertNull(s.offer(chair, 0))
        assertNull(s.offer(chair, 250))
        val first = s.offer(chair, 500)
        assertEquals("前方有椅子，很近", first!!.text)
        assertEquals(Vibe.LONG2, first.vibe)
        assertNull(s.offer(chair, 1000))
        assertNotNull("4 秒後提醒", s.offer(chair, 4600))
        // 消失：不出聲
        assertNull(s.offer(null, 5000)); assertNull(s.offer(null, 5250)); assertNull(s.offer(null, 5500))
        assertEquals("未偵測到已知障礙物", s.current())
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
}
