package tw.hackathon.wuai.judge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineAndConsentTest {

    private val manual = Profile("manual", "手動輪椅", 70.0, 10.0)

    private fun demo(key: DemoScenes.Key): Analysis {
        val scene = DemoScenes.build(key)
        val params = ParamSettings(rectWidthCm = 160.0, rectLengthCm = 200.0, nearCm = 50.0).resolve(manual, SourceKind.DEMO)
        val ann = Annotations(
            floor = scene.floor,
            obstacles = scene.obstacles.map { AnnotatedObstacle(it.poly, it.category, it.label) },
            occluders = scene.occluders,
        )
        return JudgeEngine.analyze(SourceKind.DEMO, scene.calibration, params, null, null, ann)
    }

    @Test fun `四種示範畫面得到預期結果`() {
        assertEquals(JudgeStatus.CANDIDATE, demo(DemoScenes.Key.CLEAR).result.status)
        assertEquals(JudgeStatus.CANDIDATE, demo(DemoScenes.Key.SIDE).result.status)
        val middle = demo(DemoScenes.Key.MIDDLE)
        assertEquals(JudgeStatus.BLOCKED, middle.result.status)
        assertEquals("紙箱", JudgeEngine.nearestLabel(middle.labels, middle.result.bottleneck?.yCm).label)
        assertEquals(JudgeStatus.UNKNOWN, demo(DemoScenes.Key.HIDDEN).result.status)
        assertEquals("示範預設標註", middle.origin)
    }

    @Test fun `即時鏡頭固定 90 公分，照片依行動方式與實量值`() {
        val s = ParamSettings(widthCm = 66.0)
        assertEquals(90.0, s.resolve(manual, SourceKind.LIVE).requiredCm, 0.0)
        assertEquals(86.0, s.resolve(manual, SourceKind.IMAGE).requiredCm, 0.0)
        assertEquals(400.0, ParamSettings(nearCm = 50.0, rectLengthCm = 500.0).resolve(manual, SourceKind.VIDEO).range.endCm, 0.0)
        assertEquals(550.0, ParamSettings(nearCm = 50.0, rectLengthCm = 500.0).resolve(manual, SourceKind.IMAGE).range.endCm, 0.0)
    }

    @Test fun `播放中的影片要 4 次中 3 次相同才算穩定`() {
        val s = JudgeStabilizer()
        assertEquals(null, s.offer(JudgeStatus.BLOCKED, dynamic = true).second)
        assertEquals(null, s.offer(JudgeStatus.BLOCKED, dynamic = true).second)
        assertEquals(JudgeStatus.BLOCKED, s.offer(JudgeStatus.BLOCKED, dynamic = true).second)
        assertEquals(JudgeStatus.CANDIDATE, s.offer(JudgeStatus.CANDIDATE, dynamic = false).second)
    }

    // ── 語音同意（tests/core.test.mjs）──
    @Test fun `語音同意：明確同意`() {
        for (t in listOf("好", "好的", "要", "可以", "回報", "麻煩你", "同意回報", "OK")) assertEquals(t, Consent.YES, ConsentClassifier.classify(t))
    }

    @Test fun `語音同意：明確拒絕`() {
        for (t in listOf("不要", "不用", "算了", "不用了謝謝", "先不要", "等一下")) assertEquals(t, Consent.NO, ConsentClassifier.classify(t))
    }

    @Test fun `語音同意：不清楚就不送出`() {
        for (t in listOf("", "要不要", "好不好", "什麼", "不要好了要", "嗯不", "好嗎", "好？", "是什麼", "要回報什麼", "今天好熱", "嗯", "不好意思，可以再說一次嗎")) {
            assertEquals(t, Consent.UNCLEAR, ConsentClassifier.classify(t))
        }
    }

    @Test fun `手動回報聽到的話對應類別`() {
        assertEquals("motorcycle", ConsentClassifier.categoryOf("有一台機車"))
        assertEquals("step", ConsentClassifier.categoryOf("這裡有台階"))
        assertEquals(null, ConsentClassifier.categoryOf("今天天氣很好"))
    }

    @Test fun `標註步驟與提示`() {
        assertEquals(AnnotateStep.CALIB, Annotate.step(2, false, false))
        assertEquals(AnnotateStep.DRAW, Annotate.step(4, true, false))
        assertEquals(AnnotateStep.CHOOSE, Annotate.step(4, true, true))
        assertTrue(Annotate.hint(AnnotateStep.CALIB, calibCount = 2).contains("遠右"))
    }
}
