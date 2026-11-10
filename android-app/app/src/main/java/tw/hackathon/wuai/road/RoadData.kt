package tw.hackathon.wuai.road

import tw.hackathon.wuai.judge.Profile
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * 共享路況（純 Kotlin；移植自 AI_race api.js、panels.js 與 server.py 的規則）。
 * 第一版是「展示模式」：事件只存在這支手機的記憶體，App 關掉就清空，不會送出。
 */
data class LatLon(val lat: Double, val lon: Double)

data class Segment(val id: String, val name: String, val path: List<LatLon>)

data class Route(val id: String, val name: String, val segments: List<String>, val checkedAtMs: Long)

data class Category(val id: String, val name: String, val expireHours: Double)

data class AppConfig(
    val segments: List<Segment>,
    val routes: List<Route>,
    val alternatives: Map<String, String>,
    val categories: List<Category>,
    val profiles: List<Profile>,
) {
    fun segmentName(id: String) = segments.firstOrNull { it.id == id }?.name ?: id
    fun categoryName(id: String) = categories.firstOrNull { it.id == id }?.name ?: "其他"
    fun route(id: String) = routes.firstOrNull { it.id == id }
}

enum class EventStatus(val zh: String) {
    PENDING("待確認"),
    ONSITE("現地確認"),
    CLEARED("已排除"),
    ;

    /** 狀態只能依序前進：待確認 → 現地確認 → 已排除。 */
    fun next(): EventStatus? = when (this) {
        PENDING -> ONSITE
        ONSITE -> CLEARED
        CLEARED -> null
    }
}

enum class EventSource(val zh: String) {
    AUTO("模型推估"),
    TRIGGER("人工觸發／人工標註"),
    MANUAL("使用者手動回報"),
}

data class StatusChange(val status: EventStatus, val atMs: Long)

data class RoadEvent(
    val id: String,
    val segmentId: String,
    val category: String,
    val source: EventSource,
    val summary: String,
    val observedAtMs: Long,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val status: EventStatus,
    val history: List<StatusChange>,
)

data class NewReport(
    val id: String,
    val segmentId: String,
    val category: String,
    val source: EventSource,
    val summary: String,
    val observedAtMs: Long,
)

enum class EventState { ACTIVE, EXPIRED, CLEARED }

/** 事件目前是否仍有效（未排除、未過期）。 */
fun RoadEvent.state(nowMs: Long): EventState = when {
    status == EventStatus.CLEARED -> EventState.CLEARED
    expiresAtMs <= nowMs -> EventState.EXPIRED
    else -> EventState.ACTIVE
}

class CreateResult(val event: RoadEvent, val duplicate: Boolean)

class EventStore(private val config: AppConfig, private val now: () -> Long = System::currentTimeMillis) {
    private val events = LinkedHashMap<String, RoadEvent>()
    private val listeners = mutableListOf<() -> Unit>()

    fun addListener(l: () -> Unit) { synchronized(this) { listeners += l } }

    @Synchronized
    fun list(): List<RoadEvent> = events.values.toList()

    /** 同一個 id 重送只建立一筆（「重新送出」不會重複）。 */
    fun create(r: NewReport): CreateResult {
        val result = synchronized(this) {
            events[r.id]?.let { return CreateResult(it, duplicate = true) }
            val category = config.categories.firstOrNull { it.id == r.category }
            require(category != null && config.segments.any { it.id == r.segmentId }) { "未知的路段或障礙類別" }
            val t = now()
            val saved = RoadEvent(
                id = r.id, segmentId = r.segmentId, category = r.category, source = r.source,
                summary = r.summary, observedAtMs = r.observedAtMs, createdAtMs = t,
                expiresAtMs = t + (category.expireHours * 3_600_000).roundToLong(),
                status = EventStatus.PENDING, history = listOf(StatusChange(EventStatus.PENDING, t)),
            )
            events[saved.id] = saved
            CreateResult(saved, duplicate = false)
        }
        notifyListeners()
        return result
    }

    fun setStatus(id: String, status: EventStatus): RoadEvent {
        val updated = synchronized(this) {
            val e = events[id] ?: throw NoSuchElementException("找不到事件")
            if (e.status == status) return e
            check(e.status.next() == status) { "狀態變更順序錯誤" }
            e.copy(status = status, history = e.history + StatusChange(status, now())).also { events[id] = it }
        }
        notifyListeners()
        return updated
    }

    private fun notifyListeners() {
        val ls = synchronized(this) { listeners.toList() }
        ls.forEach { it() }
    }
}

fun timeAgo(thenMs: Long, nowMs: Long): String {
    val s = max(0L, ((nowMs - thenMs) / 1000.0).roundToLong())
    return when {
        s < 60 -> "$s 秒前"
        s < 3600 -> "${(s / 60.0).roundToLong()} 分鐘前"
        s < 86400 -> "${(s / 3600.0).roundToLong()} 小時前"
        else -> "${(s / 86400.0).roundToLong()} 天前"
    }
}

/** 路線提醒（使用者 B）的判斷，與畫面分開以便測試。 */
object RouteLogic {
    class Check(val active: List<RoadEvent>, val expired: List<RoadEvent>) {
        val latest: RoadEvent? get() = active.maxByOrNull { it.createdAtMs }
    }

    fun check(route: Route, events: List<RoadEvent>, nowMs: Long): Check {
        val mine = events.filter { it.segmentId in route.segments }
        return Check(
            active = mine.filter { it.state(nowMs) == EventState.ACTIVE },
            expired = mine.filter { it.state(nowMs) == EventState.EXPIRED },
        )
    }

    sealed interface Alternative {
        data object NoneWalked : Alternative
        data object AltHasReports : Alternative
        data class Switched(val route: Route) : Alternative
    }

    /** 只切換到事先走查過、且沒有有效或過期回報的替代路線。 */
    fun alternative(config: AppConfig, routeId: String, events: List<RoadEvent>, nowMs: Long): Alternative {
        val alt = config.alternatives[routeId]?.let { config.route(it) } ?: return Alternative.NoneWalked
        val c = check(alt, events, nowMs)
        return if (c.active.isNotEmpty() || c.expired.isNotEmpty()) Alternative.AltHasReports else Alternative.Switched(alt)
    }

    fun summaryText(config: AppConfig, c: Check, nowMs: Long): String {
        val latest = c.latest
        return if (latest != null) {
            "目前路線有 ${c.active.size} 筆有效的路障回報。\n" +
                "最新一筆：${config.segmentName(latest.segmentId)}，${latest.summary}" +
                "（${timeAgo(latest.createdAtMs, nowMs)}回報，狀態：${latest.status.zh}，來源：${latest.source.zh}）"
        } else {
            "目前路線沒有有效的路障回報。（沒有回報不代表一定暢通。）"
        }
    }

    fun expiredText(c: Check): String? =
        if (c.expired.isEmpty()) null else "另有 ${c.expired.size} 筆資訊已過期，路況待確認。"
}
