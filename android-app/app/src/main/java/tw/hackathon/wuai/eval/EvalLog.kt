package tw.hackathon.wuai.eval

import java.util.Locale

/**
 * 測試紀錄（純 Kotlin，可單元測試）：上線前量漏報、誤報、延遲用。
 *
 * 分工原則：App **只記錄**，不自己算漏報率。正確答案來自 App 外面
 * （你擺的障礙物＝定點編號、你按的音量鍵、事後人工／LLM 看畫面），統計在電腦上算。
 *
 * 每一行是一個事件，欄位固定（Excel 可直接開，電腦端程式也好讀）：
 *   t_ms       事件發生的手機時間（epoch 毫秒）
 *   elapsed_ms 從開始錄製算起
 *   event      見 [Event]
 *   frame_ms   這個事件依據的那張畫面的擷取時間；畫面檔名就是 frames/<frame_ms>.jpg
 *   point      定點測試的點位編號（0＝不是定點測試）
 *   obstacle   定點測試擺的障礙物
 *   text,dir,band,urgent,key  播報內容
 *   detail     其他（偵測框、計數…），格式見各函式
 */
class EvalLog(
    private val startMs: Long,
    private val sink: (String) -> Unit,
) {
    enum class Event(val code: String) {
        START("start"),
        STOP("stop"),
        /** 存了一張畫面（每 [FrameSampler] 間隔一張，加上每次播報的那張）。 */
        FRAME("frame"),
        /** 一次物件偵測的結果（含沒偵測到東西的）。 */
        DETECT("detect"),
        /** App 決定提醒（同時震動）。 */
        CUE("cue"),
        /** 導引提醒送進語音排隊。 */
        ANNOUNCE("announce"),
        /** 語音真的開始／唸完／被打斷。 */
        SPEAK_START("speak_start"),
        SPEAK_DONE("speak_done"),
        SPEAK_STOP("speak_stop"),
        /** 測試者按音量＋：「我看到障礙物了」。 */
        MARK_SEEN("mark_seen"),
        /** 測試者按音量－：「剛才報錯了」。 */
        MARK_WRONG("mark_wrong"),
        TURN_START("turn_start"),
        TURN_END("turn_end"),
        /** 路面判斷的「認不出但擋路」或樓梯狀態改變。 */
        GROUND("ground"),
        PAUSE("pause"),
        RESUME("resume"),
        /** 定點測試換點位或換障礙物。 */
        POINT("point"),
        /** 每秒一行：App 還在跑、這一秒處理了多少畫面。中間有空白＝那段資料掉了。 */
        HEARTBEAT("heartbeat"),
    }

    /** 偵測框，座標是 0～1 比例。 */
    data class Box(val en: String, val zh: String, val score: Float, val l: Double, val t: Double, val r: Double, val b: Double)

    var point: Int = 0
        private set
    var obstacle: String = ""
        private set
    private var lastGround: String? = null

    init {
        sink(HEADER)
    }

    fun start(t: Long, detail: String) = row(t, Event.START, detail = detail)
    fun stop(t: Long) = row(t, Event.STOP)

    fun frame(frameMs: Long) = row(frameMs, Event.FRAME, frameMs = frameMs)

    /** detail＝「延遲毫秒|英文:中文:信心:左:上:右:下;…」；延遲＝畫面擷取到偵測完成。 */
    fun detect(t: Long, frameMs: Long, boxes: List<Box>, topKey: String?) {
        val list = boxes.joinToString(";") { b ->
            String.format(Locale.US, "%s:%s:%.2f:%.3f:%.3f:%.3f:%.3f", safe(b.en), safe(b.zh), b.score, b.l, b.t, b.r, b.b)
        }
        row(t, Event.DETECT, frameMs = frameMs, key = topKey.orEmpty(), detail = "${t - frameMs}|$list")
    }

    fun cue(t: Long, frameMs: Long, text: String, dir: String, band: String, urgent: Boolean, key: String, vibe: String) =
        row(t, Event.CUE, frameMs, text = text, dir = dir, band = band, urgent = urgent, key = key, detail = "vibe=$vibe;latency=${t - frameMs}")

    fun announce(t: Long, text: String, urgent: Boolean, key: String, voiceOn: Boolean) =
        row(t, Event.ANNOUNCE, text = text, urgent = urgent, key = key, detail = if (voiceOn) "" else "voice_off")

    fun speech(t: Long, event: Event, text: String, key: String) {
        require(event == Event.SPEAK_START || event == Event.SPEAK_DONE || event == Event.SPEAK_STOP)
        row(t, event, text = text, key = key)
    }

    fun mark(t: Long, seen: Boolean) = row(t, if (seen) Event.MARK_SEEN else Event.MARK_WRONG)

    fun turn(t: Long, started: Boolean) = row(t, if (started) Event.TURN_START else Event.TURN_END)

    fun pause(t: Long, paused: Boolean) = row(t, if (paused) Event.PAUSE else Event.RESUME)

    /** 只在改變時記一行。 */
    fun ground(t: Long, unknownBand: String?, stairsBand: String?) {
        val now = "unknown=${unknownBand ?: "-"};stairs=${stairsBand ?: "-"}"
        if (now == lastGround) return
        lastGround = now
        row(t, Event.GROUND, detail = now)
    }

    fun setPoint(t: Long, point: Int, obstacle: String) {
        this.point = point
        this.obstacle = obstacle
        row(t, Event.POINT, text = StaticGrid.label(point))
    }

    fun heartbeat(t: Long, frames: Int, detects: Int, scans: Int, saved: Int, skipped: Int, detectMs: Long, thermal: Int) =
        row(t, Event.HEARTBEAT, detail = "frames=$frames;detects=$detects;scans=$scans;saved=$saved;skipped=$skipped;detect_ms=$detectMs;thermal=$thermal")

    private fun row(
        t: Long, event: Event, frameMs: Long? = null,
        text: String = "", dir: String = "", band: String = "", urgent: Boolean? = null, key: String = "", detail: String = "",
    ) {
        sink(
            listOf(
                t.toString(), (t - startMs).toString(), event.code, frameMs?.toString().orEmpty(),
                point.toString(), obstacle, text, dir, band, urgent?.let { if (it) "1" else "0" }.orEmpty(), key, detail,
            ).joinToString(",") { csvField(it) },
        )
    }

    companion object {
        const val HEADER = "t_ms,elapsed_ms,event,frame_ms,point,obstacle,text,dir,band,urgent,key,detail"

        fun csvField(s: String): String =
            if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

        /** 偵測框欄位裡用「:」「;」分隔，名稱裡不能有。 */
        private fun safe(s: String) = s.ifEmpty { "unknown" }.replace(Regex("[:;,\\s]"), "_")
    }
}

/** 每隔 [intervalMs] 留一張畫面（畫面時間比上一張晚這麼多才存）。 */
class FrameSampler(private val intervalMs: Long = 250) {
    private var last = Long.MIN_VALUE

    @Synchronized
    fun take(frameMs: Long): Boolean {
        if (last != Long.MIN_VALUE && frameMs - last < intervalMs) return false
        last = frameMs
        return true
    }
}

/**
 * 定點測試的點位：6 個距離 × 3 個方位＝18 點，照順序擺障礙物。
 * 0 號＝不是定點測試（一般走路測試）。距離量「手機正下方地面 → 障礙物最靠近你的那一面」。
 */
object StaticGrid {
    val distancesM = listOf(0.5, 1.0, 1.5, 2.0, 3.0, 5.0)
    val sides = listOf("左前", "正前", "右前")
    val size: Int get() = distancesM.size * sides.size

    /** 第 [point] 點（1 起算）。 */
    fun distanceM(point: Int): Double? = if (point in 1..size) distancesM[(point - 1) / sides.size] else null
    fun side(point: Int): String? = if (point in 1..size) sides[(point - 1) % sides.size] else null

    fun label(point: Int): String {
        val d = distanceM(point) ?: return "走路測試"
        val m = if (d % 1.0 == 0.0) d.toInt().toString() else d.toString()
        return "第${point}點：$m 公尺・${side(point)}"
    }

    val obstacles = listOf("椅子", "機車", "垃圾桶", "三角錐", "紙箱", "其他")
}
