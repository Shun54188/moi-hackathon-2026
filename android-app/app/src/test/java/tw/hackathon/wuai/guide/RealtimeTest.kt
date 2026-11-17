package tw.hackathon.wuai.guide

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 校內測試回饋：語音被切斷、轉彎後反應慢、移動中判斷不穩、確認太久。 */
class RealtimeTest {

    // ── 語音排隊 ──
    private fun item(t: String, urgent: Boolean = false, at: Long = 0) = SpeechPlan.Item(t, urgent, t, at)

    @Test fun `普通提醒不打斷正在唸的話，唸完再唸最新一句`() {
        val p = SpeechPlan()
        assertEquals("A", p.submit(item("A"))!!.text)
        assertNull(p.submit(item("B")))
        assertNull(p.submit(item("C")))
        assertEquals("只留最新一句", "C", p.finished(100) { true }!!.text)
        assertNull(p.finished(200) { true })
    }

    @Test fun `前方很近可以打斷普通提醒，但不打斷另一句前方很近`() {
        val p = SpeechPlan()
        p.submit(item("左前方有機車"))
        assertEquals("前方有椅子，很近", p.submit(item("前方有椅子，很近", urgent = true))!!.text)
        assertNull(p.submit(item("前方有行人，很近", urgent = true)))
        assertEquals("前方有行人，很近", p.finished(100) { true }!!.text)
    }

    @Test fun `排太久或那件事已經不在 → 不唸；正在唸同一句 → 不重複`() {
        val p = SpeechPlan(maxWaitMs = 3000)
        p.submit(item("A"))
        assertNull(p.submit(item("A")))
        p.submit(item("B", at = 0))
        assertNull(p.finished(5000) { true })
        p.submit(item("C", at = 5000))
        p.submit(item("D", at = 5000))
        assertNull(p.finished(5100) { false })
    }

    // ── 追蹤 ──
    private fun o(label: String, l: Double, t: Double, r: Double, b: Double) = GuideObject(label, false, l, t, r, b)

    @Test fun `閃一下的誤判不報；連續 2 次才報；漏 1～2 幀不會消失`() {
        val tr = ObjectTracker()
        val chair = o("椅子", 0.4, 0.5, 0.6, 0.8)
        assertTrue(tr.update(listOf(chair)).isEmpty())
        assertEquals(1, tr.update(listOf(chair)).size)
        assertEquals("漏一幀還在", 1, tr.update(emptyList()).size)
        assertEquals(1, tr.update(emptyList()).size)
        assertTrue("漏三幀才消失", tr.update(emptyList()).isEmpty())
    }

    @Test fun `手機在晃：框跳動仍是同一個，名稱用多數決`() {
        val tr = ObjectTracker()
        tr.update(listOf(o("椅子", 0.40, 0.50, 0.50, 0.70)))
        tr.update(listOf(o("障礙物", 0.47, 0.55, 0.57, 0.75))) // 重疊很少，但中心很近
        val out = tr.update(listOf(o("椅子", 0.44, 0.52, 0.54, 0.72)))
        assertEquals(1, out.size)
        assertEquals("椅子", out.single().label)
    }

    @Test fun `變近時立刻採用新的底邊（寧可早報）`() {
        val tr = ObjectTracker()
        tr.update(listOf(o("椅子", 0.4, 0.5, 0.6, 0.7)))
        val out = tr.update(listOf(o("椅子", 0.4, 0.5, 0.6, 0.9)))
        assertEquals(0.9, out.single().bottom, 1e-9)
    }

    @Test fun `剛轉完彎：看到 1 次就輸出`() {
        val tr = ObjectTracker()
        assertEquals(1, tr.update(listOf(o("機車", 0.3, 0.5, 0.6, 0.9)), minHits = 1).size)
    }

    // ── 轉彎 ──
    @Test fun `轉 90 度：開始與結束各通知一次`() {
        val d = TurnDetector()
        val events = ArrayList<TurnDetector.Event>()
        var t = 0L
        repeat(25) { d.update(1.5, t)?.let(events::add); t += 40 } // 1 秒轉約 86 度
        assertTrue(d.turning)
        repeat(10) { d.update(0.05, t)?.let(events::add); t += 40 }
        assertEquals(listOf(TurnDetector.Event.STARTED, TurnDetector.Event.ENDED), events)
        assertFalse(d.turning)
    }

    @Test fun `走路左右晃：不算轉彎`() {
        val d = TurnDetector()
        var t = 0L
        repeat(100) { i ->
            val rate = if ((i / 5) % 2 == 0) 0.8 else -0.8 // 每 0.2 秒換方向
            assertNull(d.update(rate, t))
            t += 40
        }
    }
}
