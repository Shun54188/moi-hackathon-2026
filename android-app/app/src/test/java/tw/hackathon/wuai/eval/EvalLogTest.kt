package tw.hackathon.wuai.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 測試紀錄：欄位固定、電腦端讀得回來、不會因為文字裡有逗號而錯欄。 */
class EvalLogTest {
    private fun log(): Pair<EvalLog, MutableList<String>> {
        val lines = mutableListOf<String>()
        return EvalLog(1_000, lines::add) to lines
    }

    /** 簡單的 CSV 拆欄（支援引號），模擬電腦端讀檔。 */
    private fun parse(line: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var q = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                q && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' -> q = !q
                c == ',' && !q -> { out += sb.toString(); sb.clear() }
                else -> sb.append(c)
            }
            i++
        }
        out += sb.toString()
        return out
    }

    private val cols = EvalLog.HEADER.split(",")

    @Test fun `第一行是欄位名稱，每一行欄數都一樣`() {
        val (l, lines) = log()
        l.start(1_000, "model=x")
        l.cue(1_500, 1_200, "前方有椅子，很近", "FRONT", "NEAR", true, "FRONT|NEAR|椅子", "LONG2")
        l.speech(1_600, EvalLog.Event.SPEAK_START, "有逗號,和\"引號\"", "k")
        l.heartbeat(2_000, 10, 4, 1, 4, 0, 230, 0)
        assertEquals(EvalLog.HEADER, lines[0])
        lines.drop(1).forEach { assertEquals(it, cols.size, parse(it).size) }
        assertEquals("有逗號,和\"引號\"", parse(lines[3])[cols.indexOf("text")])
    }

    @Test fun `播報記下依據的畫面與從擷取到提醒的毫秒數`() {
        val (l, lines) = log()
        l.cue(1_500, 1_200, "前方有椅子，很近", "FRONT", "NEAR", true, "FRONT|NEAR|椅子", "LONG2")
        val r = parse(lines.last())
        assertEquals("cue", r[cols.indexOf("event")])
        assertEquals("1200", r[cols.indexOf("frame_ms")])
        assertEquals("500", r[cols.indexOf("elapsed_ms")])
        assertEquals("1", r[cols.indexOf("urgent")])
        assertTrue(r[cols.indexOf("detail")].contains("latency=300"))
    }

    @Test fun `偵測框裡的名稱不會打亂分隔符號`() {
        val (l, lines) = log()
        l.detect(1_300, 1_000, listOf(EvalLog.Box("dining table", "桌:子", 0.81f, 0.1, 0.2, 0.5, 0.9)), null)
        val detail = parse(lines.last())[cols.indexOf("detail")]
        assertEquals("300|dining_table:桌_子:0.81:0.100:0.200:0.500:0.900", detail)
        l.detect(1_400, 1_350, emptyList(), "k")
        assertEquals("沒偵測到也要記一行（才算得出漏報）", "50|", parse(lines.last())[cols.indexOf("detail")])
    }

    @Test fun `路面狀態只在改變時記`() {
        val (l, lines) = log()
        l.ground(1_100, null, null)
        l.ground(1_200, null, null)
        l.ground(1_300, "NEAR", null)
        l.ground(1_400, "NEAR", null)
        assertEquals(1 + 2, lines.size)
    }

    @Test fun `換點位後，之後每一行都帶點位與障礙物`() {
        val (l, lines) = log()
        l.setPoint(1_100, 8, "椅子")
        assertEquals("第8點：1.5 公尺・正前", parse(lines.last())[cols.indexOf("text")])
        l.mark(1_200, seen = true)
        val r = parse(lines.last())
        assertEquals("mark_seen", r[cols.indexOf("event")])
        assertEquals("8", r[cols.indexOf("point")])
        assertEquals("椅子", r[cols.indexOf("obstacle")])
    }

    @Test fun `定點共 18 點，依距離由近到遠、每個距離左中右`() {
        assertEquals(18, StaticGrid.size)
        assertEquals("第1點：0.5 公尺・左前", StaticGrid.label(1))
        assertEquals("第18點：5 公尺・右前", StaticGrid.label(18))
        assertEquals(2.0, StaticGrid.distanceM(11)!!, 0.0)
        assertEquals("右前", StaticGrid.side(12))
        assertNull(StaticGrid.distanceM(0))
        assertEquals("走路測試", StaticGrid.label(0))
    }

    @Test fun `畫面每 250 毫秒最多留一張`() {
        val s = FrameSampler(250)
        assertTrue(s.take(1_000))
        assertFalse(s.take(1_100))
        assertFalse(s.take(1_249))
        assertTrue(s.take(1_250))
        assertTrue(s.take(2_000))
    }
}
