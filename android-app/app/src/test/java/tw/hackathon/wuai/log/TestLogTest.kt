package tw.hackathon.wuai.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tw.hackathon.wuai.assess.ScanStatus
import tw.hackathon.wuai.assess.StatusKind
import tw.hackathon.wuai.feedback.SpeechFeedback

class TestLogTest {

    private var clock = 1_000_000L
    private val lines = mutableListOf<String>()
    private fun newLog() = TestLog(now = { clock }, formatTime = { "t$it" }, sink = { lines += it })

    private val front = ScanStatus(StatusKind.IN_PATH, "機車")
    private val side = ScanStatus(StatusKind.SIDE, "機車")

    @Test
    fun `標記後第一次前方障礙算出提醒秒數`() {
        val log = newLog()
        clock += 1_000
        log.mark()
        clock += 2_400
        val row = log.onStatus(front)
        assertEquals(2_400L, row.markToAlertMs)
        assertEquals(2_400L, log.lastLatencyMs())
    }

    @Test
    fun `標記只配對一次`() {
        val log = newLog()
        log.mark()
        clock += 1_000
        log.onStatus(front)
        clock += 1_000
        log.onStatus(ScanStatus.NONE)
        clock += 1_000
        assertNull(log.onStatus(front).markToAlertMs)
    }

    @Test
    fun `旁邊不算提醒，標記保留到前方出現`() {
        val log = newLog()
        log.mark()
        clock += 500
        assertNull(log.onStatus(side).markToAlertMs)
        clock += 700
        assertEquals(1_200L, log.onStatus(front).markToAlertMs)
    }

    @Test
    fun `換場景會清掉沒配對的標記，並記錄場景編號`() {
        val log = newLog()
        log.mark()
        assertEquals(2, log.nextScene())
        clock += 500
        val row = log.onStatus(front)
        assertNull(row.markToAlertMs)
        assertEquals(2, row.scene)
    }

    @Test
    fun `CSV 有表頭、中文狀態、逗號會加引號`() {
        val log = newLog()
        clock += 1_500
        log.onStatus(ScanStatus.NONE)
        assertEquals(TestLog.HEADER, lines.first())
        val last = lines.last()
        assertTrue(last, last.startsWith("t1001500,1.5,T1,狀態,未偵測到,,"))
        assertEquals("\"a,b\"", TestLog.csvField("a,b"))
        assertEquals("\"他說\"\"好\"\"\"", TestLog.csvField("他說\"好\""))
    }

    @Test
    fun `回報與不回報都有紀錄`() {
        val log = newLog()
        log.onReportAnswer(front, accepted = true)
        log.onReportAnswer(front, accepted = false)
        val events = log.snapshot().map { it.event }
        assertEquals(listOf(TestLog.Event.START, TestLog.Event.REPORT, TestLog.Event.DECLINE), events)
    }

    @Test
    fun `語音模式只念前方時不念旁邊與未偵測`() {
        val m = SpeechFeedback.Mode.FRONT_ONLY
        assertTrue(SpeechFeedback.shouldSpeak(m, StatusKind.IN_PATH))
        assertTrue(SpeechFeedback.shouldSpeak(m, StatusKind.VIEW_BLOCKED))
        assertTrue(!SpeechFeedback.shouldSpeak(m, StatusKind.SIDE))
        assertTrue(!SpeechFeedback.shouldSpeak(m, StatusKind.NONE))
        assertTrue(!SpeechFeedback.shouldSpeak(SpeechFeedback.Mode.OFF, StatusKind.IN_PATH))
    }

    @Test
    fun `念出來的文字不含括號與「安全」`() {
        val s = SpeechFeedback.spoken(ScanStatus.NONE)
        assertEquals("未偵測到已知障礙物，不代表可以通過", s)
        assertTrue(!s.contains("安全"))
    }
}
