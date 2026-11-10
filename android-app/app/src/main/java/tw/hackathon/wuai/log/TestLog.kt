package tw.hackathon.wuai.log

import tw.hackathon.wuai.assess.ScanStatus
import tw.hackathon.wuai.assess.StatusKind
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 試用紀錄（純 Kotlin，可單元測試）。
 *
 * 只記文字：時間、場景編號、事件、狀態。**不記影像**。
 *
 * 量「看得到 → 提醒」的方法：測試者一看清楚障礙物就按「標記」，
 * 下一次穩定狀態變成「前方有障礙物」時，自動算出兩者相差幾秒。
 */
class TestLog(
    private val now: () -> Long = System::currentTimeMillis,
    private val formatTime: (Long) -> String = ::defaultTime,
    private val sink: (String) -> Unit = {},
) {
    enum class Event(val zh: String) {
        START("開始"),
        SCENE("換場景"),
        MARK("標記"),
        STATUS("狀態"),
        REPORT("回報"),
        DECLINE("不回報"),
    }

    data class Row(
        val epochMs: Long,
        val elapsedMs: Long,
        val scene: Int,
        val event: Event,
        val kind: StatusKind?,
        val label: String?,
        val message: String?,
        /** 只有「狀態＝前方」且前面有未配對的標記時才有值。 */
        val markToAlertMs: Long?,
    )

    private val startMs = now()
    private val rows = mutableListOf<Row>()
    private var scene = 1
    private var pendingMarkMs: Long? = null

    init {
        sink(HEADER)
        append(Event.START)
    }

    val currentScene: Int @Synchronized get() = scene
    val size: Int @Synchronized get() = rows.size

    @Synchronized
    fun snapshot(): List<Row> = rows.toList()

    @Synchronized
    fun lastLatencyMs(): Long? = rows.lastOrNull { it.markToAlertMs != null }?.markToAlertMs

    /** 換到下一個場景（T1 → T2 …）。未配對的標記作廢。 */
    @Synchronized
    fun nextScene(): Int {
        scene++
        pendingMarkMs = null
        append(Event.SCENE)
        return scene
    }

    /** 測試者「看清楚障礙物了」。重複按以最後一次為準。 */
    @Synchronized
    fun mark(): Row {
        pendingMarkMs = now()
        return append(Event.MARK)
    }

    @Synchronized
    fun onStatus(status: ScanStatus): Row {
        val t = now()
        val latency = if (status.kind == StatusKind.IN_PATH) {
            pendingMarkMs?.let { t - it }.also { pendingMarkMs = null }
        } else {
            null
        }
        return append(Event.STATUS, status, latency, t)
    }

    @Synchronized
    fun onReportAnswer(status: ScanStatus, accepted: Boolean): Row =
        append(if (accepted) Event.REPORT else Event.DECLINE, status)

    private fun append(
        event: Event,
        status: ScanStatus? = null,
        latency: Long? = null,
        t: Long = now(),
    ): Row {
        val row = Row(
            epochMs = t,
            elapsedMs = t - startMs,
            scene = scene,
            event = event,
            kind = status?.kind,
            label = status?.label,
            message = status?.message,
            markToAlertMs = latency,
        )
        rows += row
        sink(toCsv(row))
        return row
    }

    private fun toCsv(r: Row): String = listOf(
        formatTime(r.epochMs),
        seconds(r.elapsedMs),
        "T${r.scene}",
        r.event.zh,
        r.kind?.let(::kindZh).orEmpty(),
        r.label.orEmpty(),
        r.message.orEmpty(),
        r.markToAlertMs?.let(::seconds).orEmpty(),
    ).joinToString(",") { csvField(it) }

    companion object {
        const val HEADER = "時間,經過秒數,場景,事件,狀態種類,物件,狀態文字,標記到提醒秒數"

        fun kindZh(kind: StatusKind): String = when (kind) {
            StatusKind.IN_PATH -> "前方"
            StatusKind.VIEW_BLOCKED -> "擋住視線"
            StatusKind.SIDE -> "旁邊"
            StatusKind.NONE -> "未偵測到"
        }

        fun seconds(ms: Long): String = "%.1f".format(java.util.Locale.ROOT, ms / 1000.0)

        fun csvField(s: String): String =
            if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

        private val TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        fun defaultTime(epochMs: Long): String =
            TIME_FMT.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))
    }
}
